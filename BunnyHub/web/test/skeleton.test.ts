import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { nextState } from "@/lib/online";
import { loadingText, savingText, skeletonFor, sameServer } from "@/lib/skeleton";
import { contentSecurityPolicy } from "@/lib/security-headers";

const ID = "/dashboard/123456789012345678";

describe("page skeletons", () => {
  it("match the page a link leads to", () => {
    expect(["/", "/free-games", "/deals", "/about", "/dashboard", ID, `${ID}/deals`, "/account/alerts"].map(skeletonFor)).toEqual(["home", "games", "games", "text", "servers", "server", "server", "panel"]);
    for (const p of ["/auth/login", "/auth/logout", `${ID}/state/x`, "/theme.js", "/dashboard/12"]) expect(skeletonFor(p)).toBeNull();
  });
  it("say what is loading", () => {
    expect(["/", "/deals", ID, `${ID}/deals`, "/account/else"].map(loadingText)).toEqual(["Loading Home", "Loading Deals", "Loading Overview", "Loading Deals Board", "Loading"]);
    expect(["setup", "deals", "ping:x"].map(savingText)).toEqual(["Setting up everything", "Saving the Deals Board", "Saving your changes"]);
  });
  it("keep the sidebar only within one server", () => {
    expect(sameServer(ID, `${ID}/deals`)).toBe(true);
    expect(sameServer(ID, "/dashboard/123456789012345679")).toBe(false);
    expect(sameServer("/dashboard", ID)).toBe(false);
  });
});

describe("offline", () => {
  it("is believed only when the site doesn't answer either", () => {
    expect([nextState(true, true), nextState(true, false), nextState(false, true), nextState(false, false)]).toEqual([false, false, false, true]);
  });
});

describe("the service worker", () => {
  const sw = readFileSync(new URL("../public/sw.js", import.meta.url), "utf8");
  it("stores only the offline page's own files, never a page or an answer", () => {
    expect(sw).not.toMatch(/\.put\(|cache\.add\(/);
    expect(/const FILES = (\[[^\]]+\])/.exec(sw)?.[1]).toBe('["/offline.html", "/offline.css", "/offline.js"]');
  });
  it("falls back to the stored file on an error answer, not only on a dropped connection", () => {
    expect(sw).toContain("r.ok || r.status === 304 ? r : stored(r)");
  });
  it("leaves logging in, and anything but opening a page, alone", () => {
    expect(sw).toContain('startsWith("/auth/")');
    expect(sw).toContain('request.method !== "GET"');
  });
  it("may only come from our own host", () => {
    for (const area of ["public", "dashboard"] as const) expect(contentSecurityPolicy("n", area, false)).toContain("worker-src 'self'");
  });
});
