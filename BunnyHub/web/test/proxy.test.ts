import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { config } from "@/proxy";
import { isOwnFile, methodAllowed } from "@/lib/hosts";
import { PHASE_DEVELOPMENT_SERVER } from "next/constants";
import config_ from "../next.config";

const nextConfig = config_(PHASE_DEVELOPMENT_SERVER);

const guarded = (path: string) => new RegExp(`^${config.matcher[0]}$`).test(path);

const FILES = ["/brand/icon-still.webp", "/flags/de.svg", "/favicon.ico", "/icon.png", "/theme.js", "/sw.js", "/offline.html", "/offline.css", "/offline.js"];
const LOOKALIKES = ["/sw.jsfoo", "/swxjs", "/sw.js/dashboard", "/offline.htmlfoo/dashboard", "/offline.html/x", "/offlinexhtml", "/theme.js/x", "/icon.pngx", "/favicon.ico/dashboard", "/brandfoo", "/flagsfoo", "/brand/nope", "/flags/dashboard", "/x/sw.js"];

describe("what skips the proxy", () => {
  it("is Next's own files only", () => {
    for (const p of ["/_next/static/a.js", "/_next/image"]) expect(guarded(p), p).toBe(false);
    for (const p of ["/", "/dashboard", "/auth/login", "/_next/imagefoo", "/_next/image/x", "/_next/staticfoo", ...FILES, ...LOOKALIKES]) expect(guarded(p), p).toBe(true);
  });
  it("has our files pass without a rate limit, and nothing that only looks like one", () => {
    for (const p of FILES) expect(isOwnFile(p), p).toBe(true);
    for (const p of ["/", "/dashboard", ...LOOKALIKES]) expect(isOwnFile(p), p).toBe(false);
  });
});

describe("posting", () => {
  it("works on dashboard paths of the dashboard host only", () => {
    expect(methodAllowed("POST", "dashboard", "/dashboard/123456789012345678")).toBe(true);
    expect(methodAllowed("POST", "dashboard", "/auth/logout")).toBe(true);
    for (const p of [...FILES, ...LOOKALIKES, "/_next/image/x"]) expect(methodAllowed("POST", "dashboard", p), p).toBe(false);
    for (const p of ["/", "/deals", "/sw.jsfoo"]) expect(methodAllowed("POST", "public", p), p).toBe(false);
    for (const m of ["PUT", "DELETE", "PATCH", "OPTIONS"]) expect(methodAllowed(m, "dashboard", "/dashboard")).toBe(false);
    expect(methodAllowed("POST", "any", "/healthz")).toBe(false);
  });
});

describe("the service worker's files", () => {
  it("are always asked for again", async () => {
    const all = await nextConfig.headers!();
    for (const f of ["/sw.js", "/offline.html", "/offline.css", "/offline.js"]) {
      expect(all.filter((h) => h.source === f).flatMap((h) => h.headers)).toContainEqual({ key: "Cache-Control", value: "no-cache" });
    }
  });
  it("have a kill switch that only removes", () => {
    const off = readFileSync(new URL("../scripts/sw-off.js", import.meta.url), "utf8");
    expect(off).toContain("registration.unregister()");
    expect(off).toContain("caches.delete(");
    expect(off).not.toMatch(/"fetch"|caches\.open/);
  });
});
