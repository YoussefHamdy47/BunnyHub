import type { Deal, FreeGame } from "@/server/bot-api/schemas";
import { DEAL_STORES } from "./settings";

/** A game that is free now, for the editor's preview. */
export type Sample = { game: FreeGame; art: { url: string; sharp: boolean } | null; reference: string; /** Not free now: shown as an example only. */ example?: boolean };

/** One game for each launcher: the first with a picture, never horror, mature or a key giveaway. */
export function pickSamples(games: readonly FreeGame[], reference: (g: FreeGame) => string): Record<string, Sample> {
  const out: Record<string, Sample> = {};
  for (const game of games) {
    if (out[game.store.id] || game.horror || game.mature || game.keyGiveaway || !game.claimUrl) continue;
    const url = game.image ?? game.art[0];
    if (url) out[game.store.id] = { game, art: { url, sharp: true }, reference: reference(game) };
  }
  return out;
}

/** Still free at `now`. */
export const isCurrent = (g: FreeGame, now: number) => g.endsAt === null || Date.parse(g.endsAt) > now;

const EXAMPLE_STORES = {
  "major-pc": { id: "epic", name: "Epic Games Store", platforms: "PC", by: "Epic Games" },
  "other-pc": { id: "itchio", name: "itch.io", platforms: "PC", by: "GamerPower" },
  console: { id: "playstation", name: "PlayStation", platforms: "PlayStation 5", by: "GamerPower" },
  mobile: { id: "android", name: "Android", platforms: "Android", by: "GamerPower" },
} as const;

/** A DM about no real giveaway, for a type with nothing free now. It leads nowhere. */
export function madeExample(section: keyof typeof EXAMPLE_STORES, emoji: string | null): Sample {
  const s = EXAMPLE_STORES[section];
  return {
    art: null,
    reference: "example",
    example: true,
    game: {
      id: `example:${section}`, title: "Example Game", postTitle: "Example Game", store: { id: s.id, name: s.name, emoji }, section, platforms: s.platforms, worth: null, endsAt: null, endEstimated: false,
      image: null, claimUrl: null, horror: false, detailsId: null, genres: [], popularity: null, description: "What the game is about, in a line or two.", regions: { blocked: [], only: [] }, checkoutUrl: null, postedAt: null,
      bonus: false, keyGiveaway: false, poweredBy: s.by, rating: null, mobile: [], art: [],
      publicId: null, access: { kind: section === "console" ? "unknown" : "free", service: null, until: null }, mature: null, claimSponsored: false, repeat: null,
    },
  };
}

/** The game's giveaway is over: only a picture of what a DM looked like, and no way to claim. */
export function pastExample(s: Sample): Sample {
  return { ...s, example: true, game: { ...s.game, claimUrl: null, checkoutUrl: null, mobile: [] } };
}

/** For each type: a game that is free now, else one that was, else a made-up one. */
export function typePreviews(games: readonly FreeGame[], now: number, reference: (g: FreeGame) => string, sections: readonly (keyof typeof EXAMPLE_STORES)[], emoji: (store: string) => string | null): Record<string, Sample> {
  const first = (list: readonly FreeGame[], section: string) => Object.values(pickSamples(list.filter((g) => g.section === section), reference))[0];
  return Object.fromEntries(
    sections.map((id) => {
      const live = first(games.filter((g) => isCurrent(g, now)), id);
      const past = live ? undefined : first(games, id);
      return [id, live ?? (past ? pastExample(past) : madeExample(id, emoji(EXAMPLE_STORES[id].id)))];
    }),
  );
}

export type DealSample = Pick<Deal, "id" | "title" | "priceCents" | "normalCents" | "percentOff" | "endsAt"> & { store: (typeof DEAL_STORES)[number]; rating: string };
export type DealSamples = { deals: DealSample[]; totals: Partial<Record<DealSample["store"], number>>; all: number; updatedAt: string | null };

/** The first deals of each launcher, for the Deals panel's preview. */
export function pickDeals(list: { deals: readonly Deal[]; updatedAt: string | null }, each = 4): DealSamples {
  const totals: DealSamples["totals"] = {};
  const deals: DealSample[] = [];
  let all = 0;
  for (const d of list.deals) {
    const store = DEAL_STORES.find((s) => s === d.store.id);
    if (!store || !d.rating) continue;
    all++;
    const n = (totals[store] ?? 0) + 1;
    totals[store] = n;
    if (n <= each) deals.push({ id: d.id, title: d.title, priceCents: d.priceCents, normalCents: d.normalCents, percentOff: d.percentOff, endsAt: d.endsAt, store, rating: d.rating });
  }
  return { deals, totals, all, updatedAt: list.updatedAt };
}
