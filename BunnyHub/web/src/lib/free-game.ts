import type { FreeGame } from "@/server/bot-api/schemas";

/**
 * What a free game is shown as (contract v6). Works on the server and in the browser. "Free" is only ever said for
 * access `free`: a subscription, a trial, an unknown kind or one this site doesn't know never reads as free.
 */
export type AccessLabel = { text: string; free: boolean };

export function accessLabel(game: Pick<FreeGame, "access">, formatDate: (iso: string) => string = utcDate): AccessLabel {
  const a = game.access;
  switch (a.kind) {
    case "free":
      return { text: "Free", free: true };
    case "subscription":
      return { text: a.service ? `With ${a.service.name}` : "Needs a subscription", free: false };
    case "trial":
      return { text: a.until ? `Trial until ${formatDate(a.until)}` : "Trial", free: false };
    default:
      return { text: "Giveaway", free: false };
  }
}

/** "Full game", "Key", "In-game item". */
export function kindLabel(kind: "game" | "key" | "bonus"): string {
  return kind === "bonus" ? "In-game item" : kind === "key" ? "Key" : "Full game";
}

/** The Mature label: adult-only and other mature games alike. */
export function isMature(game: Pick<FreeGame, "mature">): boolean {
  return game.mature !== null;
}

/** Art blurred until the visitor asks: horror, mature and adult-only games. */
export function blurReason(game: Pick<FreeGame, "mature" | "horror">): string | null {
  if (game.mature) return "Mature game";
  return game.horror ? "Horror game" : null;
}

/** As the bot makes it: lowercase letters and digits joined by hyphens, at most 60; "game" when none is left. */
export function slugOf(title: string): string {
  let s = title
    .normalize("NFKD")
    .replace(/\p{M}+/gu, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "");
  if (s.length > 60) s = s.slice(0, 60).replace(/-[^-]*$/, "").replace(/-+$/, "");
  return s || "game";
}

/** `/free-games/k7xq2mfa4b-celeste`; null for a game without a page yet. */
export function pagePath(game: Pick<FreeGame, "publicId" | "title">, slug?: string): string | null {
  return game.publicId ? `/free-games/${game.publicId}-${slug ?? slugOf(game.title)}` : null;
}

/** The ID part of a page address; null when it can't be one. */
export function pageId(param: string): string | null {
  const m = /^([a-z2-7]{10})(?:-[a-z0-9-]{0,80})?$/.exec(param);
  return m ? m[1]! : null;
}

/** "4 December 2026, 16:00 UTC": exact, the same for every visitor (link previews, server-rendered pages). */
export function utcDate(iso: string): string {
  const d = new Date(iso);
  const date = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "long", year: "numeric", timeZone: "UTC" }).format(d);
  const time = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", hourCycle: "h23", timeZone: "UTC" }).format(d);
  return `${date}, ${time} UTC`;
}

/** "4 December 2026": a day only, for ended games. */
export function utcDay(iso: string): string {
  return new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "long", year: "numeric", timeZone: "UTC" }).format(new Date(iso));
}

/** `rel` for a link to a store: never sends this page's address; an affiliate link is also marked sponsored. */
export function storeRel(sponsored: boolean): string {
  return sponsored ? "noopener noreferrer sponsored" : "noopener noreferrer";
}

/**
 * One card per game: the same game free in several stores becomes its first entry (the bot's order), with the other
 * stores' names, and the card opens that entry's page, which lists them all.
 */
export function oneCardPerGame<T extends Pick<FreeGame, "title" | "store">>(games: readonly T[]): { game: T; also: string[] }[] {
  const out = new Map<string, { game: T; also: string[] }>();
  for (const game of games) {
    const key = slugOf(game.title);
    const first = out.get(key);
    if (!first) out.set(key, { game, also: [] });
    else if (first.game.store.id !== game.store.id && !first.also.includes(game.store.name)) first.also.push(game.store.name);
  }
  return [...out.values()];
}
