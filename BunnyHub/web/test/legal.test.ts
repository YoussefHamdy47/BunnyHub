import { readdirSync, readFileSync, statSync } from "node:fs";
import path from "node:path";
import { describe, expect, it, vi } from "vitest";
import { decideHost, hostConfig } from "@/lib/hosts";
import { isLegalPath, LEGAL, legalListed, legalProblem, mailto, missingFacts } from "@/lib/legal";
import { ApiError } from "@/server/bot-api/schemas";
import type { CallOptions, Result } from "@/server/bot-api/client";
import { WriteState } from "@/server/guild-writes";
import { csrfToken } from "@/server/login";
import { CONFIRM_WORD, deleteMyData, exportMyData, type MyDataDeps } from "@/server/my-data";
import { fixture } from "./helpers";

const KEY = Buffer.alloc(32, 9);
const DASH = "http://localhost:3000";
const ME = "A".repeat(43);

function files(dir: string): string[] {
  return readdirSync(dir).flatMap((n) => {
    const f = path.join(dir, n);
    return statSync(f).isDirectory() ? files(f) : [f];
  });
}
const source = files(path.resolve(__dirname, "..", "src")).filter((f) => /\.tsx?$/.test(f));

describe("the legal facts", () => {
  it("stop a build for a public address while any is missing", () => {
    expect(missingFacts({ a: "x", b: "[OWNER: y]", c: " " })).toEqual(["b", "c"]);
    for (const url of ["https://bunnynexus.example", "https://localhost.example", "", undefined, "nonsense"]) expect(legalProblem(url, { b: "[OWNER: y]" }), String(url)).toContain("b");
    expect(legalProblem("http://127.0.0.1:3000", { b: "[OWNER: y]" })).toBeNull();
    expect(legalProblem("https://bunnynexus.example", { b: "done" })).toBeNull();
  });

  it("are only written in lib/legal.ts, and the contact is the only email in the site", () => {
    for (const f of source) {
      const text = readFileSync(f, "utf8");
      if (f.endsWith(`lib${path.sep}legal.ts`)) continue;
      expect(text.includes("[OWNER:"), f).toBe(false);
      expect(text.match(/[\w.+-]+@(gmail|outlook|hotmail|proton)[\w.]*/gi), f).toBeNull();
    }
    expect(missingFacts()).toEqual(expect.arrayContaining(["operator", "contact"]));
    expect(JSON.stringify(LEGAL)).not.toContain("@");
  });

  it("make a mail link only once the contact is real", () => {
    expect(mailto("owner@example.com")).toBe("mailto:owner@example.com");
    expect(mailto("[OWNER: contact email]")).toBeNull();
    expect(mailto(" ")).toBeNull();
    expect(mailto(LEGAL.contact)).toBeNull();
  });

  it("list the pages on this computer, and on a public address only when all are filled", () => {
    const facts = { operator: "Test Person", contact: "owner@example.com" };
    for (const url of ["http://127.0.0.1:3000", "http://localhost:3000"]) expect(legalListed(url), url).toBe(true);
    for (const url of ["https://bunnynexus.example", "https://localhost.example", "", "nonsense"]) {
      expect(legalListed(url, { ...facts, effective: "[OWNER: date]" }), url).toBe(false);
      expect(legalListed(url, facts), url).toBe(true);
    }
    const there = hostConfig({ PUBLIC_URL: "https://bunny.example", DASHBOARD_URL: "https://app.bunny.example" });
    const here = hostConfig({ PUBLIC_URL: "http://127.0.0.1:3000", DASHBOARD_URL: "http://localhost:3000" });
    for (const p of ["/privacy", "/terms", "/privacy/", "/terms/x"]) {
      expect(isLegalPath(p)).toBe(true);
      expect(decideHost(there, "bunny.example", p), p).toEqual({ kind: "not-found" });
      expect(decideHost({ ...there, legal: true }, "bunny.example", p), p).toEqual({ kind: "serve", area: "public" });
      expect(decideHost(here, "127.0.0.1:3000", p), p).toEqual({ kind: "serve", area: "public" });
    }
    expect(isLegalPath("/privacyx")).toBe(false);
    expect(decideHost(there, "bunny.example", "/about")).toEqual({ kind: "serve", area: "public" });
  });

  it("guard every link and both pages", () => {
    const read = (f: string) => readFileSync(path.resolve(__dirname, "..", "src", f), "utf8");
    for (const p of ["privacy", "terms"]) expect(read(`app/${p}/page.tsx`)).toContain("if (!hostConfig().legal) notFound();");
    expect(read("components/site/legal-notice.tsx")).toContain("if (!legal) return null;");
    expect(read("app/layout.tsx")).toContain('legal ? to("/privacy") : null');
    const linking = source.filter((f) => /["`}]\/(privacy|terms)["`]/.test(readFileSync(f, "utf8"))).map((f) => path.basename(f) + path.basename(path.dirname(f)));
    expect(linking.sort()).toEqual(["layout.tsxapp", "legal-notice.tsxsite", "page.tsxterms", "skeleton.tslib"]);
  });

  it("claim nothing that isn't known", () => {
    for (const p of ["privacy", "terms"]) {
      const text = readFileSync(path.resolve(__dirname, "..", "src", "app", p, "page.tsx"), "utf8");
      expect(text).not.toMatch(/GDPR[- ]compliant|100% secure|fully secure|arbitrat|class action|representative|data protection officer/i);
    }
  });
});

type R = Result<unknown>;
const api = (error: string, status: number): R => ({ ok: false, failure: { kind: "api", status, error: ApiError.parse({ error, message: "x" }) } });
const gone: R = { ok: true, status: 200, data: fixture("me-data-deleted.json") };

function deps(answer: R | (() => Promise<R>), over: Partial<MyDataDeps> = {}) {
  const calls: CallOptions<unknown>[] = [];
  const call = vi.fn(async (o: CallOptions<unknown>) => {
    calls.push(o);
    return typeof answer === "function" ? answer() : answer;
  });
  const d: MyDataDeps = { token: ME, headers: new Headers({ origin: DASH }), cookieKey: KEY, dashboardOrigin: DASH, bot: { call } as unknown as MyDataDeps["bot"], state: new WriteState(), ...over };
  return { d, calls };
}
const ok = { csrf: csrfToken(KEY, ME), confirm: CONFIRM_WORD };

describe("deleting your data", () => {
  it("is one call with your own session", async () => {
    const { d, calls } = deps(gone);
    expect(await deleteMyData(ok, d)).toBe("deleted");
    expect(calls).toHaveLength(1);
    expect(calls[0]).toMatchObject({ method: "DELETE", path: "/me/data", session: ME });
    expect(calls[0]!.body).toBeUndefined();
  });

  it("asks nothing of the bot without the login, our page and the typed word", async () => {
    const { d, calls } = deps(gone);
    expect(await deleteMyData(ok, { ...d, token: undefined })).toBe("out");
    expect(await deleteMyData(ok, { ...d, token: "short" })).toBe("out");
    expect(await deleteMyData({ ...ok, csrf: csrfToken(KEY, "B".repeat(43)) }, d)).toBe("refused");
    expect(await deleteMyData({ ...ok, csrf: undefined }, d)).toBe("refused");
    expect(await deleteMyData(ok, { ...d, headers: new Headers({ origin: "https://evil.example" }) })).toBe("refused");
    expect(await deleteMyData(ok, { ...d, headers: new Headers() })).toBe("refused");
    for (const confirm of ["", "delete", "DELETE!", undefined, 5]) expect(await deleteMyData({ ...ok, confirm }, d)).toBe("typed");
    expect(calls).toHaveLength(0);
  });

  it("is deleted only when the bot says so", async () => {
    const at = async (r: R) => deleteMyData(ok, deps(r).d);
    expect(await at(api("reauth", 403))).toBe("reauth");
    expect(await at(api("busy", 503))).toBe("incomplete");
    expect(await at(api("writes_off", 503))).toBe("paused");
    expect(await at(api("rate_limited", 429))).toBe("limited");
    expect(await at(api("no_session", 401))).toBe("out");
    expect(await at(api("still_saving", 202))).toBe("unknown");
    expect(await at(api("server_error", 500))).toBe("restarting");
    expect(await at({ ok: false, failure: { kind: "unreachable", status: 0, reason: "x", sent: true } })).toBe("unknown");
    expect(await at({ ok: false, failure: { kind: "unreachable", status: 0, reason: "x", sent: false } })).toBe("restarting");
    expect(await at({ ok: false, failure: { kind: "bad_response", status: 200, reason: "x" } })).toBe("unknown");
  });

  it("runs once at a time and can be tried again", async () => {
    let finish = (): void => {};
    const { d, calls } = deps(() => new Promise<R>((r) => (finish = () => r(gone))));
    const first = deleteMyData(ok, d);
    expect(await deleteMyData(ok, d)).toBe("running");
    finish();
    expect(await first).toBe("deleted");
    expect(calls).toHaveLength(1);
    const again = deleteMyData(ok, d);
    finish();
    expect(await again).toBe("deleted");
  });
});

describe("downloading your data", () => {
  it("is the bot's answer for your own session, as JSON", async () => {
    const { d, calls } = deps({ ok: true, status: 200, data: fixture("me-export.json") });
    const out = await exportMyData({ csrf: ok.csrf }, d);
    expect(out.kind === "file" && JSON.parse(out.json)).toEqual(fixture("me-export.json"));
    expect(calls[0]).toMatchObject({ path: "/me/export", session: ME });
  });

  it("needs the login and our page", async () => {
    const { d, calls } = deps(gone);
    expect(await exportMyData(ok, { ...d, token: undefined })).toEqual({ kind: "out" });
    expect(await exportMyData({ csrf: "x" }, d)).toEqual({ kind: "refused" });
    expect(calls).toHaveLength(0);
    expect(await exportMyData(ok, deps(api("unavailable", 503)).d)).toEqual({ kind: "failed" });
    expect(await exportMyData(ok, deps(api("no_session", 401)).d)).toEqual({ kind: "out" });
  });
});
