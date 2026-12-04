import "server-only";
import { createHash } from "node:crypto";
import type { DealWithArt } from "@/components/games/deal-card";
import type { Included } from "@/components/games/console-cards";
import type { Featured } from "@/components/games/hero";
import type { GameWithArt } from "@/components/games/game-card";
import type { Tick } from "@/components/games/ticker";
import { centsToDollars, endsIn } from "@/lib/format";
import { starCount } from "@/lib/discord-text";
import { isMediaUrl } from "@/lib/media";
import type { Console, Deal, FreeGame } from "./bot-api/schemas";
import { sharpArt } from "./public-data";

/** Turns the bot's answers into what the pages show, choosing art that is sharp where it is shown. */

/** Widest a card gets: one column on a large phone or two on a tablet. */
const CARD_WIDTH = 300;
/** The hero's art at its widest; only art twice as wide is featured. */
const HERO_WIDTH = 872;
const HERO_MAX = 5;
const MAJOR = new Set(["epic", "steam", "gog", "ubisoft", "ea", "battlenet"]);

/** Discord's own emoji for the stores deals name but whose icon the deals list doesn't carry (DealStore's badges). */
const DEAL_EMOJI: Record<string, string> = {
  steam: "705062577817780315",
  gog: "1572185523924115587",
  epic: "824679104220626954",
  playstation: "1572185535043215361",
  xbox: "1572185536851091466",
  nintendo: "1572185538616631337",
  humble: "1574402743584686252",
  fanatical: "1574402745560080434",
  gmg: "1574402747262959688",
};
const emoji = (id: string) => (DEAL_EMOJI[id] ? `https://cdn.discordapp.com/emojis/${DEAL_EMOJI[id]}.png` : null);

export function withArt(games: FreeGame[]): Promise<GameWithArt[]> {
  return Promise.all(games.map(async (game) => ({ game, art: await sharpArt([game.image, ...game.art], CARD_WIDTH) })));
}

/** Most popular first (the bot's order): major launchers, free with nothing needed, no key giveaways, horror or mature games, and only art sharp at this size. */
export async function heroes(games: FreeGame[], now: number): Promise<Featured[]> {
  const fit = games.filter((g) => MAJOR.has(g.store.id) && !g.keyGiveaway && !g.horror && !g.mature && g.access.kind === "free" && g.claimUrl);
  const art = await Promise.all(fit.slice(0, 12).map((g) => sharpArt([g.image, ...g.art.slice(1), ...g.art.slice(0, 1)], HERO_WIDTH)));
  return fit
    .slice(0, 12)
    .map((g, i) => ({ g, a: art[i] }))
    .filter((x) => x.a?.sharp)
    .slice(0, HERO_MAX)
    .map(({ g, a }) => ({
      id: g.id,
      title: g.title,
      art: a!.url,
      store: { name: g.store.name, emoji: g.store.emoji },
      worth: g.worth,
      ends: endsIn(g.endsAt, g.endEstimated, now).text,
      description: g.description,
      rating: g.rating ? `${g.rating.percent}% of ${starCount(g.rating.reviews)} Steam reviews` : null,
      claimUrl: g.claimUrl!,
    }));
}

export function dealsWithArt(deals: Deal[]): Promise<DealWithArt[]> {
  return Promise.all(deals.map(async (deal) => ({ deal, art: await sharpArt([deal.image], CARD_WIDTH), emoji: emoji(deal.store.id) })));
}

/** The ticker starts with the best deals (the bot's ranking); a deal without a picture waits for one. */
export function ticks(deals: Deal[]): Tick[] {
  return deals
    .filter((d) => isMediaUrl(d.image))
    .slice(0, 30)
    .map((d) => ({ id: d.id, title: d.title, art: d.image!, was: centsToDollars(d.normalCents), price: centsToDollars(d.priceCents), off: d.percentOff, url: d.url, store: d.store.name }));
}

export async function psPlusGames(c: Console): Promise<Included[]> {
  return Promise.all(
    (c.psPlus?.games ?? []).map(async (g) => ({
      id: g.name,
      title: g.name,
      art: await sharpArt([g.image], CARD_WIDTH),
      service: "PS Plus" as const,
      emoji: emoji("playstation"),
      meta: g.platforms.join(", ") || null,
      description: g.description,
      url: g.url,
    })),
  );
}

export async function gamePassGames(c: Console): Promise<Included[]> {
  return Promise.all(
    c.gamePass.map(async (g) => ({
      id: g.id,
      title: g.title,
      art: await sharpArt([g.image], CARD_WIDTH),
      service: "Game Pass" as const,
      emoji: emoji("xbox"),
      meta: g.genre,
      description: null,
      url: g.url,
    })),
  );
}

/** A reference shaped like the one on real posts (12 hex characters); each real post has its own. */
export function exampleReference(game: FreeGame): string {
  return createHash("sha256").update(game.id).digest("hex").slice(0, 12);
}

/** "1 December to 4 January" from the dates the PlayStation Blog gave. */
export function claimDates(ps: NonNullable<Console["psPlus"]>): string | null {
  const f = (d: string) => new Date(`${d}T00:00:00Z`).toLocaleDateString("en-GB", { day: "numeric", month: "long", timeZone: "UTC" });
  if (ps.from && ps.until) return `${f(ps.from)} to ${f(ps.until)}`;
  return ps.until ? `until ${f(ps.until)}` : ps.from ? `from ${f(ps.from)}` : null;
}
