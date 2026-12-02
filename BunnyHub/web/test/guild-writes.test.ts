import { describe, expect, it, vi } from "vitest";
import type { z } from "zod";
import type { Change } from "@/lib/write-input";
import type { CallOptions, Result } from "@/server/bot-api/client";
import { ApiError, WriteResult } from "@/server/bot-api/schemas";
import { PAUSE_SHOWN_MS, request, runWrite, WriteState, type WriteDeps } from "@/server/guild-writes";
import { csrfToken } from "@/server/login";
import { fixture } from "./helpers";

type R = Result<z.infer<typeof WriteResult>>;
const KEY = Buffer.alloc(32, 9);
const DASH = "http://localhost:3000";
const ALICE = "A".repeat(43);
const BOB = "B".repeat(43);
const GUILD = "100000000000000001";
const OTHER = "100000000000000002";
const CHANNEL = "200000000000000001";
const V = "3b485c7675c58139e1d5e1cc8641c7ab";
const good = WriteResult.parse(fixture("write-result.json"));
const answerFor = (id: string): R => ({ ok: true, status: 200, data: { ...good, guild: { ...good.guild, id } } });
const done = answerFor(GUILD);
const api = (name: string, status: number): R => ({ ok: false, failure: { kind: "api", status, error: ApiError.parse(fixture(name)) } });

const fields = { channelId: CHANNEL, roleId: null, launchers: ["playstation"], reminderHours: 0 as const, reminderPing: false, keepLauncherPings: false, postCurrent: "auto" as const };
const section: Change = { kind: "section.save", section: "console", ...fields };

function bot(answer: () => Promise<R> | R = () => done) {
  const calls: CallOptions<unknown>[] = [];
  const call = vi.fn(async (o: CallOptions<unknown>) => {
    calls.push(o);
    return answer();
  });
  return { calls, bot: { call } as unknown as WriteDeps["bot"] };
}
const deps = (b: WriteDeps["bot"], over: Partial<WriteDeps> = {}): WriteDeps => ({ token: ALICE, headers: new Headers({ origin: DASH }), cookieKey: KEY, dashboardOrigin: DASH, bot: b, state: new WriteState(), ...over });
const input = (over: Record<string, unknown> = {}) => ({ guildId: GUILD, v: V, csrf: csrfToken(KEY, ALICE), submit: crypto.randomUUID(), change: section, ...over });

describe("a settings write", () => {
  it("makes exactly one call with the session and the validated fields only", async () => {
    const b = bot();
    expect((await runWrite(input(), deps(b.bot))).kind).toBe("saved");
    expect(b.calls).toHaveLength(1);
    expect(b.calls[0]).toMatchObject({ method: "PUT", path: `/guilds/${GUILD}/free-games/console`, session: ALICE });
    expect(b.calls[0]!.body).toEqual({ v: V, ...fields });
  });

  it("sends every change to its own endpoint", () => {
    const at = (c: Change) => {
      const r = request(GUILD, V, c);
      return `${r.method} ${r.path} ${Object.keys(r.body as object).join()}`;
    };
    expect(at({ kind: "section.off", section: "mobile" })).toBe(`DELETE /guilds/${GUILD}/free-games/mobile v`);
    expect(at({ kind: "launcher.ping", launcher: "epic", roleId: null })).toBe(`PUT /guilds/${GUILD}/channel-pings v,launcher,roleId`);
    expect(at({ kind: "deals.save", channelId: CHANNEL, style: "posts", roleId: null, pingStores: [], pingEveryHours: 24 })).toBe(`PUT /guilds/${GUILD}/deals-board v,channelId,style,roleId,pingStores,pingEveryHours`);
    expect(at({ kind: "deals.off" })).toBe(`DELETE /guilds/${GUILD}/deals-board v`);
    expect(at({ kind: "deals.auto" })).toBe(`POST /guilds/${GUILD}/deals-board/auto-setup v`);
    expect(at({ kind: "picker.post", channelId: CHANNEL })).toBe(`PUT /guilds/${GUILD}/role-picker v,channelId`);
    expect(at({ kind: "setup", reuseExisting: true })).toBe(`POST /guilds/${GUILD}/setup-everything v,reuseExisting`);
  });

  it("refuses a cross-site POST, and a missing, wrong or look-alike Origin", async () => {
    const bad: Record<string, string>[] = [
      { origin: "https://evil.example" },
      { origin: "http://127.0.0.1:3000" },
      { origin: "http://localhost:3000.evil.example" },
      { origin: "null" },
      { origin: "https://evil.example", "sec-fetch-site": "same-origin" },
      {},
      { "sec-fetch-site": "cross-site" },
      { "sec-fetch-site": "same-site" },
      { "sec-fetch-site": "none" },
    ];
    for (const h of bad) {
      const b = bot();
      expect((await runWrite(input(), deps(b.bot, { headers: new Headers(h) }))).kind, JSON.stringify(h)).toBe("blocked");
      expect(b.calls).toHaveLength(0);
    }
    expect((await runWrite(input(), deps(bot().bot, { headers: new Headers({ "sec-fetch-site": "same-origin" }) }))).kind).toBe("saved");
  });

  it("refuses a missing, altered or someone else's CSRF token", async () => {
    for (const csrf of [undefined, "", 1, csrfToken(KEY, BOB), `${csrfToken(KEY, ALICE)}x`, csrfToken(Buffer.alloc(32, 1), ALICE)]) {
      const b = bot();
      expect((await runWrite(input({ csrf }), deps(b.bot))).kind).toBe("blocked");
      expect(b.calls).toHaveLength(0);
    }
  });

  it("asks for a login without a session, and when the bot says it expired", async () => {
    const b = bot();
    for (const token of [null, "", "short", `${ALICE};`]) expect((await runWrite(input(), deps(b.bot, { token }))).kind).toBe("login");
    expect(b.calls).toHaveLength(0);
    expect((await runWrite(input(), deps(bot(() => api("error-no-session.json", 401)).bot))).kind).toBe("login");
  });

  it("refuses tampered fields before the bot is asked", async () => {
    const change = (over: object) => input({ change: { ...section, ...over } });
    const deals = { kind: "deals.save", channelId: CHANNEL, style: "posts", roleId: null, pingStores: [], pingEveryHours: 24 };
    const bad: unknown[] = [
      null,
      "x",
      [],
      {},
      input({ extra: 1 }),
      input({ guildId: `${GUILD}/../${OTHER}` }),
      input({ guildId: "1" }),
      input({ guildId: 1 }),
      input({ v: "x" }),
      input({ v: V.toUpperCase() }),
      input({ submit: "again" }),
      input({ change: { kind: "delete.everything" } }),
      input({ change: { kind: "setup", reuseExisting: "yes" } }),
      input({ change: { kind: "deals.off", guildId: OTHER } }),
      change({ section: "../deals-board" }),
      change({ section: "__proto__" }),
      change({ channelId: "@everyone" }),
      change({ channelId: null }),
      change({ roleId: "400000000000000001?x" }),
      change({ launchers: [] }),
      change({ launchers: ["epic", "epic"] }),
      change({ launchers: ["../x"] }),
      change({ launchers: Array.from({ length: 13 }, (_, i) => `l${i}`) }),
      change({ reminderHours: 12 }),
      change({ reminderHours: "6" }),
      change({ reminderPing: true }),
      change({ keepLauncherPings: true, roleId: "400000000000000001" }),
      change({ postCurrent: "always" }),
      change({ admin: true }),
      input({ change: { ...deals, pingStores: ["epic"] } }),
      input({ change: { ...deals, pingEveryHours: 1 } }),
    ];
    for (const raw of bad) {
      const b = bot();
      expect((await runWrite(raw, deps(b.bot))).kind, JSON.stringify(raw)).toBe("blocked");
      expect(b.calls).toHaveLength(0);
    }
  });

  it("runs a replayed submit once", async () => {
    const b = bot();
    const d = deps(b.bot);
    const raw = input();
    expect((await runWrite(raw, d)).kind).toBe("saved");
    expect((await runWrite(raw, d)).kind).toBe("duplicate");
    expect(b.calls).toHaveLength(1);
  });

  it("runs one write at a time for a person and server, and lets others through", async () => {
    const waiting: ((r: R) => void)[] = [];
    const b = bot(() => new Promise<R>((r) => waiting.push(r)));
    const d = deps(b.bot);
    const first = runWrite(input(), d);
    expect((await runWrite(input(), d)).kind).toBe("duplicate");
    const bobs = runWrite(input({ csrf: csrfToken(KEY, BOB) }), { ...d, token: BOB });
    expect(b.calls).toHaveLength(2);
    waiting.forEach((release) => release(done));
    expect([(await first).kind, (await bobs).kind]).toEqual(["saved", "saved"]);
  });

  it("frees the lock when the call throws", async () => {
    const state = new WriteState();
    const bad = bot(() => Promise.reject(new Error("boom")));
    await expect(runWrite(input(), deps(bad.bot, { state }))).rejects.toThrow();
    expect((await runWrite(input(), deps(bot().bot, { state }))).kind).toBe("saved");
  });

  it("leaves another server and a lost permission to the bot, and passes its refusal on", async () => {
    const b = bot(() => api("error-forbidden.json", 403));
    expect((await runWrite(input({ guildId: OTHER }), deps(b.bot))).kind).toBe("forbidden");
    expect(b.calls[0]!.path).toContain(OTHER);
    expect(b.calls[0]!.session).toBe(ALICE);
  });

  it("never passes on another server's settings", async () => {
    expect(await runWrite(input(), deps(bot(() => answerFor(OTHER)).bot))).toEqual({ kind: "unknown" });
  });

  it("keeps two people's sessions, replays and limits apart", async () => {
    const state = new WriteState();
    const b = bot();
    const submit = crypto.randomUUID();
    await runWrite(input({ submit }), deps(b.bot, { state }));
    expect((await runWrite(input({ submit, csrf: csrfToken(KEY, BOB) }), deps(b.bot, { state, token: BOB }))).kind).toBe("saved");
    expect(b.calls.map((c) => c.session)).toEqual([ALICE, BOB]);
    let last = "";
    for (let i = 0; i < 100 && last !== "limited"; i++) last = (await runWrite(input(), deps(b.bot, { state }))).kind;
    expect(last).toBe("limited");
    expect((await runWrite(input({ csrf: csrfToken(KEY, BOB) }), deps(b.bot, { state, token: BOB }))).kind).toBe("saved");
  });

  it("never puts the session, key or CSRF token in the answer", async () => {
    const text = JSON.stringify(await runWrite(input(), deps(bot().bot)));
    for (const secret of [ALICE, csrfToken(KEY, ALICE), KEY.toString("hex"), KEY.toString("base64")]) expect(text).not.toContain(secret);
  });

  it("shows paused writes for a minute, or until one works", async () => {
    let now = 1_000;
    const state = new WriteState(() => now);
    const off = () => runWrite(input(), deps(bot(() => api("error-writes-off.json", 503)).bot, { state }));
    expect((await off()).kind).toBe("paused");
    expect(state.paused()).toBeTruthy();
    now += PAUSE_SHOWN_MS + 1;
    expect(state.paused()).toBeNull();
    await off();
    await runWrite(input(), deps(bot().bot, { state }));
    expect(state.paused()).toBeNull();
  });
});
