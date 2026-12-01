import "server-only";
import { botApi } from "./bot-api/client";
import { PageCounts } from "./bot-api/page-counts";
import { ReadCache, type Cached } from "./bot-api/read-cache";
import { FreeList, Stats, type FreeList as FreeListT, type Stats as StatsT } from "./bot-api/schemas";

/**
 * The public pages' data: Bot API public reads through the 60 s cache (section 8.4), and page counts sent to the
 * bot once a minute (section 6.4). One instance per server process (kept on globalThis so dev reloads don't
 * start a second timer).
 */
type Shared = { cache: ReadCache; counts: PageCounts; timer?: ReturnType<typeof setInterval> };
const g = globalThis as typeof globalThis & { __bunnyPublic?: Shared };
const shared: Shared = (g.__bunnyPublic ??= { cache: new ReadCache(), counts: new PageCounts() });

export const FLUSH_EVERY_MS = 60_000;

function startFlushing() {
  if (shared.timer) return;
  shared.timer = setInterval(() => {
    void shared.counts.flush((rows) => botApi().call({ method: "POST", path: "/stats", body: { rows }, schema: null }));
  }, FLUSH_EVERY_MS);
  shared.timer.unref?.();
}

export async function freeGames(): Promise<Cached<FreeListT> | null> {
  return shared.cache.get("free", () => botApi().call({ path: "/public/free", schema: FreeList }));
}

export async function stats(): Promise<Cached<StatsT> | null> {
  return shared.cache.get("stats", () => botApi().call({ path: "/public/stats", schema: Stats }));
}

/** Count a page view; `ref` is the ?ref= value (only "discord" and "topgg" are kept). */
export function countView(path: string, ref: string | string[] | undefined): void {
  startFlushing();
  shared.counts.record(path, { view: true, ref: typeof ref === "string" ? ref : null });
}

/** The time a page is rendered at, for "ends in" and "checked … ago" (pages are rendered per request). */
export function renderTime(): number {
  return Date.now();
}
