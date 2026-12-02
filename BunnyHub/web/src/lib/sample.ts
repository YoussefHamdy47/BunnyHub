import type { Deal, FreeGame } from "@/server/bot-api/schemas";
import { DEAL_STORES } from "./settings";

/** A game that is free now, for the editor's preview. */
export type Sample = { game: FreeGame; art: { url: string; sharp: boolean } | null; reference: string };

/** One game for each launcher: the first with a picture, never horror or a key giveaway. */
export function pickSamples(games: readonly FreeGame[], reference: (g: FreeGame) => string): Record<string, Sample> {
  const out: Record<string, Sample> = {};
  for (const game of games) {
    if (out[game.store.id] || game.horror || game.keyGiveaway || !game.claimUrl) continue;
    const url = game.image ?? game.art[0];
    if (url) out[game.store.id] = { game, art: { url, sharp: true }, reference: reference(game) };
  }
  return out;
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
