import { describe, expect, it } from "vitest";
import { bucketKey, clientKey, isCloudflare } from "@/lib/client-ip";
import { decideHost, hostConfig } from "@/lib/hosts";
import { isEmojiUrl, isMediaUrl, MEDIA_HOSTS, VIDEO_HOSTS } from "@/lib/media";
import { IDLE_MS, LIMITS, RateLimiter } from "@/lib/rate-limit";
import { contentSecurityPolicy } from "@/lib/security-headers";
import { serverEnv } from "@/server/env";
import { fixture } from "./helpers";

describe("website rate limits (section 10.1)", () => {
  it.each(Object.entries(LIMITS))("%s: the burst passes, the next one waits, then it refills", (cls, { perMinute, burst }) => {
    let now = 0;
    const limiter = new RateLimiter(() => now);
    for (let i = 0; i < burst; i++) expect(limiter.take(cls as keyof typeof LIMITS, "ip").allowed).toBe(true);
    const refused = limiter.take(cls as keyof typeof LIMITS, "ip");
    expect(refused).toEqual({ allowed: false, retryAfter: Math.ceil(60 / perMinute) });
    expect(limiter.take(cls as keyof typeof LIMITS, "other ip").allowed).toBe(true);
    now += Math.ceil(60_000 / perMinute);
    expect(limiter.take(cls as keyof typeof LIMITS, "ip").allowed).toBe(true);
  });

  it("forgets idle buckets and stays bounded", () => {
    let now = 0;
    const limiter = new RateLimiter(() => now, 100);
    for (let i = 0; i < 40; i++) limiter.take("page", "ip");
    expect(limiter.take("page", "ip").allowed).toBe(false);
    now += IDLE_MS + 1;
    expect(limiter.take("page", "ip").allowed).toBe(true);
    for (let i = 0; i < 1_000; i++) limiter.take("page", `ip${i}`);
    expect(limiter.size).toBe(100);
  });
});

describe("client address", () => {
  it("uses X-Real-IP, IPv6 by /64, and 'local' without it", () => {
    expect(clientKey(new Headers({ "x-real-ip": "203.0.113.9" }), false)).toBe("203.0.113.9");
    expect(clientKey(new Headers({ "x-real-ip": "2001:db8:1:2:3:4:5:6" }), false)).toBe("2001:db8:1:2::/64");
    expect(bucketKey("2001:db8::1")).toBe("2001:db8:0:0::/64");
    expect(clientKey(new Headers(), false)).toBe("local");
  });

  it("trusts CF-Connecting-IP only when the connection comes from Cloudflare", () => {
    expect(isCloudflare("104.16.1.1")).toBe(true);
    expect(isCloudflare("2606:4700::1")).toBe(true);
    expect(isCloudflare("203.0.113.9")).toBe(false);
    expect(clientKey(new Headers({ "x-real-ip": "104.16.1.1", "cf-connecting-ip": "198.51.100.7" }), true)).toBe("198.51.100.7");
    expect(clientKey(new Headers({ "x-real-ip": "203.0.113.9", "cf-connecting-ip": "198.51.100.7" }), true)).toBe("203.0.113.9");
    expect(clientKey(new Headers({ "x-real-ip": "104.16.1.1", "cf-connecting-ip": "198.51.100.7" }), false)).toBe("104.16.1.1");
  });
});

describe("host routing (section 8.2)", () => {
  const cfg = hostConfig({ PUBLIC_URL: "http://127.0.0.1:3000", DASHBOARD_URL: "http://localhost:3000", REDIRECT_HOSTS: "web.up.railway.app" });

  it("serves public pages only on the public host", () => {
    expect(decideHost(cfg, "127.0.0.1:3000", "/free-games")).toEqual({ kind: "serve", area: "public" });
    expect(decideHost(cfg, "localhost:3000", "/free-games")).toEqual({ kind: "not-found" });
  });

  it("serves dashboard routes only on the dashboard host", () => {
    expect(decideHost(cfg, "localhost:3000", "/dashboard/123")).toEqual({ kind: "serve", area: "dashboard" });
    expect(decideHost(cfg, "localhost:3000", "/auth/login")).toEqual({ kind: "serve", area: "dashboard" });
    expect(decideHost(cfg, "127.0.0.1:3000", "/dashboard")).toEqual({ kind: "not-found" });
    expect(decideHost(cfg, "127.0.0.1:3000", "/account/alerts")).toEqual({ kind: "not-found" });
  });

  it("404s any other host, redirects Railway's own domain, and serves /healthz everywhere", () => {
    expect(decideHost(cfg, "evil.example:3000", "/")).toEqual({ kind: "not-found" });
    expect(decideHost(cfg, null, "/")).toEqual({ kind: "not-found" });
    expect(decideHost(cfg, "web.up.railway.app", "/free-games", "?ref=discord")).toEqual({ kind: "redirect", location: "http://127.0.0.1:3000/free-games?ref=discord", status: 308 });
    expect(decideHost(cfg, "healthcheck.railway.app", "/healthz")).toEqual({ kind: "serve", area: "any" });
  });

  it("refuses unsafe host settings", () => {
    expect(() => hostConfig({ PUBLIC_URL: "http://bunny.example", DASHBOARD_URL: "http://localhost:3000" })).toThrow(/https/);
    expect(() => hostConfig({ PUBLIC_URL: "https://a.example/", DASHBOARD_URL: "https://b.example" })).toThrow(/trailing/);
    expect(() => hostConfig({ PUBLIC_URL: "https://a.example", DASHBOARD_URL: "https://a.example" })).toThrow(/different/);
  });
});

describe("CSP and media hosts (section 9.4)", () => {
  it("uses exactly the contract's media hosts", () => {
    expect([...MEDIA_HOSTS].sort()).toEqual([...(fixture("media-hosts.json") as { hosts: string[] }).hosts].sort());
    expect(VIDEO_HOSTS.length).toBeGreaterThan(0);
  });

  it("is strict: a nonce, no unsafe-inline, nothing but the media hosts for art", () => {
    const csp = contentSecurityPolicy("abc", "public", false);
    expect(csp).toContain("script-src 'self' 'nonce-abc' 'strict-dynamic'");
    expect(csp).toContain("frame-ancestors 'none'");
    expect(csp).toContain("form-action 'none'");
    expect(csp).not.toContain("unsafe-inline");
    expect(csp).not.toContain("unsafe-eval");
    expect(csp).not.toMatch(/img-src[^;]* https:(\s|;|$)/);
    for (const h of MEDIA_HOSTS) expect(csp).toContain(`https://${h}`);
    expect(csp).toMatch(/media-src https:\/\/video\./);
    expect(contentSecurityPolicy("abc", "dashboard", false)).not.toContain("steamstatic");
    expect(contentSecurityPolicy("abc", "public", true)).toContain("'unsafe-eval'");
    expect(csp).toContain("https://cdn.discordapp.com/emojis/");
    expect(contentSecurityPolicy("abc", "dashboard", false, "https://pub.example")).toContain("form-action 'self' https://pub.example");
  });

  it("lets next/image load only allowed https media", () => {
    expect(isMediaUrl("https://cdn1.epicgames.com/a.jpg")).toBe(true);
    expect(isMediaUrl("http://cdn1.epicgames.com/a.jpg")).toBe(false);
    expect(isMediaUrl("https://img.example.com/racer.png")).toBe(false);
    expect(isMediaUrl("https://cdn1.epicgames.com:444/a.jpg")).toBe(false);
    expect(isEmojiUrl("https://cdn.discordapp.com/emojis/1.png")).toBe(true);
    expect(isEmojiUrl("https://cdn.discordapp.com/attachments/1.png")).toBe(false);
  });
});

describe("server config (section 9.2)", () => {
  const good = { BOT_API_URL: "http://127.0.0.1:8081", BOT_API_KEY: Buffer.alloc(32, 1).toString("base64"), BOT_API_KEY_ID: "1" };

  it("accepts a 32-byte key", () => {
    expect(serverEnv(good).botApiKey.length).toBe(32);
  });

  it("refuses a short key and names only the variable", () => {
    const short = Buffer.alloc(16, 1).toString("base64");
    expect(() => serverEnv({ ...good, BOT_API_KEY: short })).toThrow("Website config is invalid: BOT_API_KEY");
    try {
      serverEnv({ ...good, BOT_API_KEY: short });
    } catch (e) {
      expect(String(e)).not.toContain(short);
    }
  });

  it("refuses to run with any NEXT_PUBLIC_ variable", () => {
    expect(() => serverEnv({ ...good, NEXT_PUBLIC_BOT_API_KEY: "x" })).toThrow(/NEXT_PUBLIC_/);
  });
});
