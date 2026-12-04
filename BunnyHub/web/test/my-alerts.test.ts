import { describe, expect, it, vi } from "vitest";
import { limitLine, offText, ordered, reconcile, unsaved, type AlertsOutcome } from "@/lib/alerts";
import type { CallOptions, Failure, Result } from "@/server/bot-api/client";
import { Alerts, ApiError } from "@/server/bot-api/schemas";
import { WriteState } from "@/server/guild-writes";
import { csrfToken } from "@/server/login";
import { changeAlerts, jsonBody, turnOffAlerts, type AlertsDeps } from "@/server/my-alerts";
import { fixture } from "./helpers";

const KEY = Buffer.alloc(32, 9);
const DASH = "http://localhost:3000";
const ALICE = "A".repeat(43);
const BOB = "B".repeat(43);
const on = Alerts.parse(fixture("me-alerts.json"));
const off = Alerts.parse(fixture("me-alerts-off.json"));
const pending = Alerts.parse(fixture("me-alerts-pending.json"));
const V = off.v;

const ok = (data: unknown): Result<unknown> => ({ ok: true, status: 200, data });
const fail = (failure: Failure): Result<unknown> => ({ ok: false, failure });
const api = (status: number, error: Record<string, unknown>) => fail({ kind: "api", status, error: ApiError.parse({ message: "x", ...error }) });
const saved = ok({ message: "m", alerts: on });
const isOff = ok({ message: "m", alerts: off, stillSending: 0 });

function bot(answer: (o: CallOptions<unknown>) => Promise<Result<unknown>> | Result<unknown> = (o) => (o.method === "DELETE" ? isOff : saved)) {
  const calls: CallOptions<unknown>[] = [];
  const call = vi.fn(async (o: CallOptions<unknown>) => {
    calls.push(o);
    return answer(o);
  });
  return { calls, bot: { call } as unknown as AlertsDeps["bot"] };
}
const deps = (b: AlertsDeps["bot"], over: Partial<AlertsDeps> = {}): AlertsDeps => ({ token: ALICE, headers: new Headers({ origin: DASH }), cookieKey: KEY, dashboardOrigin: DASH, bot: b, state: new WriteState(), ...over });
const base = () => ({ csrf: csrfToken(KEY, ALICE), submit: crypto.randomUUID() as string });
const save = (over: Record<string, unknown> = {}) => ({ kind: "save", v: V, sections: ["major-pc"], ...base(), ...over });
const test = (over: Record<string, unknown> = {}) => ({ kind: "test", ...base(), ...over });

describe("a change to your own DMs", () => {
  it("is one call that names nobody", async () => {
    const b = bot();
    expect(await changeAlerts(save(), deps(b.bot))).toEqual({ kind: "saved", alerts: on });
    expect(b.calls).toHaveLength(1);
    expect(b.calls[0]).toMatchObject({ method: "PUT", path: "/me/alerts", session: ALICE, body: { v: V, sections: ["major-pc"] } });
    await changeAlerts(test(), deps(b.bot));
    expect(b.calls[1]).toMatchObject({ method: "POST", path: "/me/alerts/test", session: ALICE });
    expect(b.calls[1]!.body).toBeUndefined();
    await turnOffAlerts(base(), deps(b.bot));
    expect(b.calls[2]).toMatchObject({ method: "DELETE", path: "/me/alerts", session: ALICE });
    expect(b.calls[2]!.body).toBeUndefined();
  });

  it("refuses a wrong Origin or CSRF token, and asks for a login without a session", async () => {
    const b = bot();
    for (const run of [(o: object, d: AlertsDeps) => changeAlerts({ ...save(), ...o }, d), (o: object, d: AlertsDeps) => turnOffAlerts({ ...base(), ...o }, d)]) {
      for (const h of [{ origin: "https://evil.example" }, { origin: "null" }, { "sec-fetch-site": "cross-site" }, {}] as Record<string, string>[]) expect((await run({}, deps(b.bot, { headers: new Headers(h) }))).kind).toBe("blocked");
      for (const csrf of [undefined, "", csrfToken(KEY, BOB), 1]) expect((await run({ csrf }, deps(b.bot))).kind).toBe("blocked");
      for (const token of [null, "short"]) expect((await run({}, deps(b.bot, { token }))).kind).toBe("login");
      expect((await run({}, deps(b.bot, { cookieKey: null }))).kind).toBe("blocked");
      // Another person's page can't act with this session.
      expect((await run({}, deps(b.bot, { token: BOB }))).kind).toBe("blocked");
    }
    expect(b.calls).toHaveLength(0);
  });

  it("never sends without v, with nothing picked, or with anything else", async () => {
    const b = bot();
    const bad = [save({ v: undefined }), save({ v: "" }), save({ v: "z".repeat(32) }), save({ sections: [] }), save({ sections: undefined }), save({ sections: ["pc"] }), save({ sections: ["mobile", "mobile"] }), save({ userId: "1" }), save({ submit: "x" }), test({ v: V }), { ...base(), kind: "off" }];
    for (const x of bad) expect((await changeAlerts(x, deps(b.bot))).kind, JSON.stringify(x)).toBe("blocked");
    for (const x of [{ ...base(), v: V }, { csrf: csrfToken(KEY, ALICE) }]) expect((await turnOffAlerts(x, deps(b.bot))).kind).toBe("blocked");
    for (const x of [undefined, null, "x", 1, []]) expect((await changeAlerts(x, deps(b.bot))).kind).toBe("blocked");
    expect(b.calls).toHaveLength(0);
  });

  it("runs one at a time, and the same submit once", async () => {
    let release = () => {};
    const b = bot((o) => (o.method === "DELETE" ? isOff : new Promise((r) => (release = () => r(saved)))));
    const d = deps(b.bot);
    const x = save();
    const first = changeAlerts(x, d);
    expect((await changeAlerts(save(), d)).kind).toBe("duplicate");
    expect((await changeAlerts(test(), d)).kind).toBe("duplicate");
    // Turn Off doesn't wait for it.
    expect((await turnOffAlerts(base(), d)).kind).toBe("off");
    release();
    expect((await first).kind).toBe("saved");
    expect((await changeAlerts(x, d)).kind).toBe("duplicate");
    const o = base();
    expect((await turnOffAlerts(o, d)).kind).toBe("off");
    expect((await turnOffAlerts(o, d)).kind).toBe("duplicate");
  });

  it("saves and tests can't use up Turn Off's allowance, nor can paused changes stop it", async () => {
    const b = bot((o) => (o.method === "DELETE" ? isOff : api(503, { error: "writes_off", message: "Paused." })));
    const d = deps(b.bot, { state: new WriteState(() => 1_000_000) });
    const kinds: string[] = [];
    for (let i = 0; i < 12; i++) kinds.push((await changeAlerts(i % 2 ? test() : save(), d)).kind);
    expect(kinds.slice(0, 5)).toEqual(Array(5).fill("paused"));
    expect(kinds.slice(5)).toEqual(Array(7).fill("limited"));
    expect(d.state.paused()).toBe("Paused.");
    for (let i = 0; i < 10; i++) expect((await turnOffAlerts(base(), d)).kind).toBe("off");
  });

  const outcomes: [string, Result<unknown>, AlertsOutcome["kind"], AlertsOutcome["kind"]][] = [
    ["nothing was sent", fail({ kind: "unreachable", status: 0, reason: "x", sent: false }), "restarting", "restarting"],
    ["a lost answer", fail({ kind: "unreachable", status: 0, reason: "x", sent: true }), "unknown", "unknown"],
    ["a refused signature", fail({ kind: "unauthorized", status: 401 }), "restarting", "restarting"],
    ["an answer of another version", fail({ kind: "bad_response", status: 200, reason: "x" }), "unknown", "unknown"],
    ["a bot that knows no v", api(400, { error: "bad_request" }), "later", "later"],
    ["a bot that knows no Turn Off", api(405, { error: "method_not_allowed" }), "later", "later"],
    ["not found", api(404, { error: "not_found" }), "later", "later"],
    ["busy", api(503, { error: "busy" }), "later", "later"],
    ["the database failing", api(503, { error: "unavailable" }), "unknown", "unknown"],
    ["still saving", api(503, { error: "still_saving" }), "still_saving", "still_saving"],
    ["logged out", api(401, { error: "no_session" }), "login", "login"],
    ["too many", api(429, { error: "rate_limited", retryAfter: 7 }), "limited", "limited"],
    ["a conflict", api(409, { error: "conflict", alerts: off }), "conflict", "conflict"],
    ["a conflict without the DMs", api(409, { error: "conflict" }), "unknown", "unknown"],
    ["an unknown reason", api(422, { error: "refused", reason: "new_reason" }), "later", "later"],
  ];
  it.each(outcomes)("%s", async (_n, r, change, turnOff) => {
    const b = bot(() => r);
    expect((await changeAlerts(save(), deps(b.bot))).kind).toBe(change);
    expect((await changeAlerts(test(), deps(b.bot))).kind).toBe(change);
    expect((await turnOffAlerts(base(), deps(b.bot))).kind).toBe(turnOff);
    expect(b.calls, "never sent twice").toHaveLength(3);
  });

  it("says why it was refused", async () => {
    for (const reason of ["full", "disabled", "pending", "dm_closed", "no_shared_server", "dm_unknown"]) {
      expect(await changeAlerts(save(), deps(bot(() => api(422, { error: "refused", reason })).bot))).toEqual({ kind: "refused", reason });
    }
  });

  it("off is off even when it couldn't be read back, with what may still arrive", async () => {
    const b = bot(() => ok({ message: "m", alerts: null, stillSending: 1 }));
    expect(await turnOffAlerts(base(), deps(b.bot))).toEqual({ kind: "off", alerts: null, stillSending: 1 });
  });

  it("reads only small JSON", async () => {
    const req = (body: string, type = "application/json") => new Request("http://x/", { method: "POST", body, headers: { "content-type": type } });
    expect(await jsonBody(req('{"a":1}'))).toEqual({ a: 1 });
    expect(await jsonBody(req('{"a":1}', "text/plain"))).toBeUndefined();
    expect(await jsonBody(req("{"))).toBeUndefined();
    expect(await jsonBody(req(JSON.stringify("x".repeat(5000))))).toBeUndefined();
  });
});

describe("contract v4 and v5 never mix", () => {
  it("an answer of either version isn't read as the other", () => {
    const v4 = { enabled: true, subscribed: true, sections: ["mobile"] };
    expect(Alerts.safeParse(v4).success).toBe(false);
    for (const key of Object.keys(on)) expect(Alerts.safeParse({ ...on, [key]: undefined }).success, key).toBe(false);
    expect(Alerts.safeParse({ ...on, subscribed: true }).success).toBe(false);
  });
});

describe("the page's own rules", () => {
  const at = (a: Alerts, over: Partial<Alerts>): Alerts => ({ ...a, ...over });
  it("knows what isn't saved", () => {
    expect(unsaved(off, [])).toBe(false);
    expect(unsaved(off, ["mobile"])).toBe(true);
    expect(unsaved(on, ["mobile", "major-pc"])).toBe(false);
    expect(unsaved(on, [])).toBe(true);
    expect(ordered(["mobile", "x", "major-pc"])).toEqual(["major-pc", "mobile"]);
  });
  it("leaves out today's count when it isn't known", () => {
    expect(limitLine(on)).toBe("At most 5 DMs a day, so a busy day can’t flood your DMs. Games past that aren’t sent later. 2 sent today.");
    expect(limitLine(at(on, { sentToday: null }))).toBe("At most 5 DMs a day, so a busy day can’t flood your DMs. Games past that aren’t sent later.");
    expect(limitLine(off)).toBe("At most 5 DMs a day, so a busy day can’t flood your DMs. Games past that aren’t sent later.");
  });
  it("says what may still arrive", () => {
    expect(offText(0)).toBe("DMs are off.");
    expect(offText(1)).toBe("DMs are off. One message already being sent may still arrive.");
    expect(offText(3)).toBe("DMs are off. 3 messages already being sent may still arrive.");
  });
  const other = { v: "f".repeat(32) };
  it("the same DMs change nothing", () => {
    expect(reconcile(on, at(on, { sentToday: 4 }), ["mobile"])).toEqual({ picked: ["mobile"], ask: false, note: null });
  });
  it("a change in Discord is shown when nothing is unsaved", () => {
    const r = reconcile(on, at(on, { ...other, sections: ["console"] }), ["major-pc", "mobile"]);
    expect(r).toMatchObject({ picked: ["console"], ask: false });
    expect(r.note).toContain("changed in Discord");
  });
  it("and asked about when something is", () => {
    expect(reconcile(on, at(on, { ...other, sections: ["console"] }), ["mobile"])).toMatchObject({ picked: ["mobile"], ask: true });
    // Saved again with the same types, or changed to the same: nothing to ask.
    expect(reconcile(on, at(on, other), ["mobile"])).toMatchObject({ picked: ["mobile"], ask: false, note: null });
    expect(reconcile(on, at(on, { ...other, sections: ["mobile"] }), ["mobile"])).toMatchObject({ picked: ["mobile"], ask: false });
  });
  it("turned off in Discord: shown as off, unsaved picks kept, nothing else picked", () => {
    expect(reconcile(on, off, ["major-pc", "mobile"])).toMatchObject({ picked: [], ask: false, note: "DMs were turned off in Discord or another tab." });
    expect(reconcile(on, off, ["mobile"])).toMatchObject({ picked: ["mobile"], ask: false });
    expect(reconcile(pending, off, ["console"]).note).toBe("DMs are off. The setup didn’t finish.");
  });
  it("turned on in another tab", () => {
    expect(reconcile(off, on, [])).toMatchObject({ picked: ["major-pc", "mobile"], ask: false });
    expect(reconcile(off, on, ["console"])).toMatchObject({ picked: ["console"], ask: true });
    expect(reconcile(pending, on, ["console"])).toMatchObject({ ask: true });
  });
});
