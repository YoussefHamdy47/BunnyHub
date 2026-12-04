import "server-only";
import { botApi, type Result } from "./bot-api/client";
import { PageCounts } from "./bot-api/page-counts";
import { ReadCache, type Cached } from "./bot-api/read-cache";
import * as S from "./bot-api/schemas";
import { isMediaUrl } from "@/lib/media";
import { imageSize } from "./image-size";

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

export async function freeGames(): Promise<Cached<S.FreeList> | null> {
  return shared.cache.get("free", () => botApi().call({ path: "/public/free", schema: S.FreeList }), (d) => d.loading);
}

/** A game page's answer: the page, or the bot's plain "not found" (kept like a page, so unknown IDs cost one call a minute). */
export type PageRead = { found: true; page: S.FreePage } | { found: false };

/**
 * One free game's page (contract v6), cached like the list. Null only when the bot can't be reached and has never
 * answered for this ID; a game that isn't shown is `{ found: false }`, never null.
 */
export async function freePage(publicId: string): Promise<Cached<PageRead> | null> {
  return shared.cache.get<PageRead>(`game:${publicId}`, async (): Promise<Result<PageRead>> => {
    const r = await botApi().call({ path: `/public/free/${encodeURIComponent(publicId)}`, schema: S.FreePage });
    if (r.ok) return { ok: true as const, status: r.status, data: { found: true as const, page: r.data } };
    if (r.failure.kind === "api" && r.failure.status === 404) return { ok: true as const, status: 404, data: { found: false as const } };
    return r;
  });
}

export async function deals(): Promise<Cached<S.DealList> | null> {
  // For about a minute after a start the bot has no art for its deals yet: that answer counts as loading too.
  return shared.cache.get("deals", () => botApi().call({ path: "/public/deals?limit=100", schema: S.DealList }), (d) => d.loading || d.deals.every((x) => !x.image));
}

export async function consoleNews(): Promise<Cached<S.Console> | null> {
  return shared.cache.get("console", () => botApi().call({ path: "/public/console", schema: S.Console }), (d) => d.loading);
}

export async function commands(): Promise<Cached<S.Commands> | null> {
  return shared.cache.get("commands", () => botApi().call({ path: "/public/commands", schema: S.Commands }), (d) => d.commands.length === 0);
}

export async function stats(): Promise<Cached<S.Stats> | null> {
  // A bot that has just started knows no servers and no month totals yet: those zeros never replace real numbers.
  return shared.cache.get("stats", () => botApi().call({ path: "/public/stats", schema: S.Stats }), (d) => d.servers === 0 || d.month.games === 0);
}

/** Art for a box `width` CSS pixels wide: the first candidate that is sharp there on a 2x screen, else the largest. */
export async function sharpArt(candidates: (string | null)[], width: number, ratio = 16 / 9): Promise<{ url: string; sharp: boolean; width: number } | null> {
  let best: { url: string; sharp: boolean; width: number } | null = null;
  for (const url of candidates) {
    const size = await imageSize(url);
    if (!url || !isMediaUrl(url)) continue;
    // Not measurable right now (a slow host): shown small rather than not at all.
    if (!size) {
      best ??= { url, sharp: false, width: 0 };
      continue;
    }
    // The part of the picture that fills the box, after cropping to the box's shape.
    const usable = Math.min(size.width, Math.round(size.height * ratio));
    if (usable >= width * 2) return { url, sharp: true, width: usable };
    if (!best || usable > best.width) best = { url, sharp: false, width: usable };
  }
  return best;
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
