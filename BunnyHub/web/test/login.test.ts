import { createHash } from "node:crypto";
import { describe, expect, it } from "vitest";
import { safeNext } from "@/lib/session-cookie";
import { sizeOf } from "@/server/image-size";
import { authorizeUrl, csrfOk, csrfToken, LOGIN_MAX_AGE_S, newPending, sameOrigin, sameText, seal, unseal } from "@/server/login";

const KEY = Buffer.alloc(32, 9);
const DASH = "http://localhost:3000";
const SESSION = "A".repeat(43);

describe("login (section 7.1)", () => {
  it("returns only to the dashboard and account pages", () => {
    for (const ok of ["/dashboard", "/dashboard/123456789012345678", "/dashboard/123456789012345678/free-games", "/dashboard/123456789012345678/deals", "/dashboard/123456789012345678/roles", "/dashboard/123456789012345678/setup", "/account", "/account/alerts", "/account/alerts?type=major-pc&back=%2Ffree-games%2Fabcdefgh23-celeste", "/account/alerts?back=%2Ffree-games%2Fabcdefgh23"]) expect(safeNext(ok)).toBe(ok);
    for (const bad of [null, "", "//evil.example", "https://evil.example", "/dashboard/../x", "/dashboard/123", "/dashboard/123456789012345678/state", "/dashboard/123456789012345678/free-games/x", "/auth/login", "/account/alerts?x=1", "/account/alerts?type=major-pc&back=%2F%2Fevil.example", "/account/alerts?type=major-pc&back=https%3A%2F%2Fevil.example", "/account/alerts?back=%2Fdashboard", "/\\evil"])
      expect(safeNext(bad), String(bad)).toBe("/dashboard");
  });

  it("keeps the pending login in a cookie only this key can read", () => {
    const p = newPending("/account");
    const sealed = seal(KEY, p);
    expect(unseal(KEY, sealed)).toEqual(p);
    expect(sealed).not.toContain(p.verifier);
    expect(unseal(Buffer.alloc(32, 8), sealed)).toBeNull();
    expect(unseal(KEY, undefined)).toBeNull();
    const parts = sealed.split(".");
    const flipped = Buffer.from(parts[3]!, "base64url");
    flipped[0]! ^= 1;
    expect(unseal(KEY, [...parts.slice(0, 3), flipped.toString("base64url")].join("."))).toBeNull();
    expect(unseal(KEY, sealed.replace("v1", "v2"))).toBeNull();
  });

  it("expires after 10 minutes", () => {
    const p = newPending("/dashboard", 1_000_000_000_000);
    const sealed = seal(KEY, p);
    expect(unseal(KEY, sealed, 1_000_000_000_000 + LOGIN_MAX_AGE_S * 1000)).not.toBeNull();
    expect(unseal(KEY, sealed, 1_000_000_000_000 + (LOGIN_MAX_AGE_S + 1) * 1000)).toBeNull();
  });

  it("uses fresh state and a 43-character verifier every time, and compares state exactly", () => {
    const a = newPending(null);
    const b = newPending(null);
    expect(a.state).not.toBe(b.state);
    expect(a.verifier).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(sameText(a.state, a.state)).toBe(true);
    expect(sameText(a.state, b.state)).toBe(false);
  });

  it("asks Discord for identify and guilds with PKCE", () => {
    const p = newPending(null);
    const u = new URL(authorizeUrl("123456789012345678", `${DASH}/auth/callback`, p));
    expect(u.origin + u.pathname).toBe("https://discord.com/oauth2/authorize");
    expect(Object.fromEntries(u.searchParams)).toEqual({
      response_type: "code",
      client_id: "123456789012345678",
      scope: "identify guilds",
      redirect_uri: `${DASH}/auth/callback`,
      state: p.state,
      code_challenge: createHash("sha256").update(p.verifier).digest("base64url"),
      code_challenge_method: "S256",
    });
    expect(u.toString()).not.toContain(p.verifier);
  });
});

describe("CSRF (section 9.3)", () => {
  const good = csrfToken(KEY, SESSION);
  it("needs our Origin and this session's token", () => {
    expect(csrfOk(KEY, SESSION, good, new Headers({ origin: DASH }), DASH)).toBe(true);
    expect(csrfOk(KEY, SESSION, "x", new Headers({ origin: DASH }), DASH)).toBe(false);
    expect(csrfOk(KEY, SESSION, null, new Headers({ origin: DASH }), DASH)).toBe(false);
    expect(csrfOk(KEY, "B".repeat(43), good, new Headers({ origin: DASH }), DASH)).toBe(false);
    expect(csrfOk(KEY, SESSION, good, new Headers({ origin: "https://evil.example" }), DASH)).toBe(false);
  });
  it("without an Origin, only a same-origin fetch passes", () => {
    expect(sameOrigin(new Headers({ "sec-fetch-site": "same-origin" }), DASH)).toBe(true);
    expect(sameOrigin(new Headers({ "sec-fetch-site": "cross-site" }), DASH)).toBe(false);
    expect(sameOrigin(new Headers(), DASH)).toBe(false);
    expect(sameOrigin(new Headers({ origin: "null" }), DASH)).toBe(false);
  });
});

describe("picture sizes", () => {
  it("reads PNG, GIF, WebP and JPEG headers", () => {
    const png = Buffer.alloc(24);
    png.writeUInt32BE(0x89504e47, 0);
    png.writeUInt32BE(1920, 16);
    png.writeUInt32BE(1080, 20);
    expect(sizeOf(png)).toEqual({ width: 1920, height: 1080 });
    const gif = Buffer.from("GIF89a\x40\x01\xc8\x00", "latin1");
    expect(sizeOf(gif)).toEqual({ width: 320, height: 200 });
    const jpeg = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0, 4, 0, 0, 0xff, 0xc2, 0, 17, 8, 4, 56, 7, 128, 3, 0, 0, 0]);
    expect(sizeOf(jpeg)).toEqual({ width: 1920, height: 1080 });
    const webp = Buffer.alloc(30);
    webp.write("RIFF", 0, "latin1");
    webp.write("WEBPVP8X", 8, "latin1");
    webp.writeUIntLE(2559, 24, 3);
    webp.writeUIntLE(1439, 27, 3);
    expect(sizeOf(webp)).toEqual({ width: 2560, height: 1440 });
  });
  it("says nothing for anything else", () => {
    expect(sizeOf(Buffer.from("<html>hello there, not a picture</html>"))).toBeNull();
    expect(sizeOf(Buffer.alloc(3))).toBeNull();
  });
});
