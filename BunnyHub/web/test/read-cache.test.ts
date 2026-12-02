import { describe, expect, it } from "vitest";
import type { Result } from "@/server/bot-api/client";
import { ReadCache } from "@/server/bot-api/read-cache";

const ok = (data: number): Result<number> => ({ ok: true, status: 200, data });
const down: Result<number> = { ok: false, failure: { kind: "unreachable", status: 0, reason: "TypeError", sent: false } };
const tick = () => new Promise((r) => setTimeout(r, 0));

describe("public read cache (section 8.4)", () => {
  it("serves a fresh answer for 60 s without asking again", async () => {
    let now = 0;
    let calls = 0;
    const cache = new ReadCache(60_000, 10, () => now);
    const load = async () => ok(++calls);
    expect((await cache.get("k", load))?.data).toBe(1);
    now = 59_999;
    expect((await cache.get("k", load))?.data).toBe(1);
    expect(calls).toBe(1);
  });

  it("serves stale while one refresh runs, then the new answer", async () => {
    let now = 0;
    let calls = 0;
    const cache = new ReadCache(60_000, 10, () => now);
    const load = async () => ok(++calls);
    await cache.get("k", load);
    now = 61_000;
    const stale = await Promise.all([cache.get("k", load), cache.get("k", load), cache.get("k", load)]);
    expect(stale.map((s) => [s?.data, s?.stale])).toEqual([[1, true], [1, true], [1, true]]);
    await tick();
    expect(calls).toBe(2);
    expect(await cache.get("k", load)).toMatchObject({ data: 2, stale: false });
  });

  it("keeps serving the last good answer while the bot is down", async () => {
    let now = 0;
    const cache = new ReadCache(60_000, 10, () => now);
    await cache.get("k", async () => ok(5));
    now = 10 * 60_000;
    expect(await cache.get("k", async () => down)).toMatchObject({ data: 5, stale: true });
    await tick();
    expect(await cache.get("k", async () => down)).toMatchObject({ data: 5, stale: true });
  });

  it("answers null only when the bot never answered", async () => {
    const cache = new ReadCache();
    expect(await cache.get("k", async () => down)).toBeNull();
  });

  it("holds at most maxEntries keys", async () => {
    const cache = new ReadCache(60_000, 2);
    for (const k of ["a", "b", "c"]) await cache.get(k, async () => ok(1));
    let asked = false;
    await cache.get("a", async () => {
      asked = true;
      return ok(1);
    });
    expect(asked).toBe(true);
  });
});

describe("answers the bot marks as still loading (just started)", () => {
  const loading = (n: number) => n === 0;

  it("never replace a good answer", async () => {
    let now = 0;
    const cache = new ReadCache(60_000, 10, () => now);
    await cache.get("k", async () => ok(7), loading);
    now = 61_000;
    await cache.get("k", async () => ok(0), loading);
    await tick();
    expect((await cache.get("k", async () => ok(0), loading))?.data).toBe(7);
  });

  it("are asked for again after 5 s, not 60, and the new answer is waited for", async () => {
    let now = 0;
    let calls = 0;
    const cache = new ReadCache(60_000, 10, () => now);
    const load = async () => ok(calls++ === 0 ? 0 : 6);
    expect((await cache.get("k", load, loading))?.data).toBe(0);
    now = 4_999;
    expect((await cache.get("k", load, loading))?.data).toBe(0);
    expect(calls).toBe(1);
    now = 5_000;
    expect((await cache.get("k", load, loading))?.data).toBe(6);
  });
});
