import { describe, expect, it } from "vitest";
import type { Result } from "@/server/bot-api/client";
import { MAX_COUNT, PageCounts, type Row } from "@/server/bot-api/page-counts";

const T0 = Date.parse("2026-12-02T10:15:00Z");
const sent204: Result<undefined> = { ok: true, status: 204, data: undefined };
const unavailable: Result<undefined> = { ok: false, failure: { kind: "api", status: 503, error: { error: "unavailable", message: "m" } } };

describe("page counts and the /stats resend rule", () => {
  it("counts views, known refs and clicks per hour and path", () => {
    const counts = new PageCounts(() => T0);
    counts.record("/free-games", { view: true, ref: "discord" });
    counts.record("/free-games", { view: true, ref: "evil" });
    counts.record("/free-games", { click: true });
    counts.record("/Bad Path", { view: true });
    expect(counts.pending()).toEqual([{ hour: "2026-12-02T10:00:00Z", path: "/free-games", views: 2, refs: { discord: 1 }, clicks: 1 }]);
  });

  it("keeps the rows when the bot answers 503 during a MongoDB outage, and sends them with the next batch", async () => {
    let now = T0;
    const counts = new PageCounts(() => now);
    counts.record("/", { view: true });
    expect(await counts.flush(async () => unavailable)).toBe("kept");
    now += 60_000;
    counts.record("/", { view: true });
    let batch: Row[] = [];
    const result = await counts.flush(async (rows) => {
      batch = rows;
      return sent204;
    });
    expect(result).toBe("sent");
    expect(batch).toEqual([{ hour: "2026-12-02T10:00:00Z", path: "/", views: 2, refs: {}, clicks: 0 }]);
    expect(counts.pending()).toEqual([]);
  });

  it("keeps the rows when the bot can't be reached", async () => {
    const counts = new PageCounts(() => T0);
    counts.record("/", { view: true });
    expect(await counts.flush(async () => Promise.reject(new Error("down")))).toBe("kept");
    expect(counts.pending()).toHaveLength(1);
  });

  it("keeps counting while a batch is out", async () => {
    const counts = new PageCounts(() => T0);
    counts.record("/", { view: true });
    const result = await counts.flush(async () => {
      counts.record("/", { view: true });
      return unavailable;
    });
    expect(result).toBe("kept");
    expect(counts.pending()[0]!.views).toBe(2);
  });

  it("drops rows older than 2 hours, as the bot would", () => {
    let now = T0;
    const counts = new PageCounts(() => now);
    counts.record("/", { view: true });
    now += 3 * 60 * 60_000;
    expect(counts.pending()).toEqual([]);
  });

  it("drops a batch the bot calls malformed (400) instead of blocking later ones", async () => {
    const counts = new PageCounts(() => T0);
    counts.record("/", { view: true });
    const bad: Result<undefined> = { ok: false, failure: { kind: "api", status: 400, error: { error: "bad_request", message: "m" } } };
    expect(await counts.flush(async () => bad)).toBe("dropped");
    expect(counts.pending()).toEqual([]);
  });

  it("caps each count at 10,000", () => {
    const counts = new PageCounts(() => T0);
    for (let i = 0; i < MAX_COUNT + 5; i++) counts.record("/", { view: true });
    expect(counts.pending()[0]!.views).toBe(MAX_COUNT);
  });
});
