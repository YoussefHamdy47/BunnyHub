import "server-only";
import { createHash } from "node:crypto";
import type { DealWithArt } from "@/components/games/deal-card";
import type { Included } from "@/components/games/console-cards";
import type { ConsoleEntry, Leaving } from "@/components/games/console-page";
import { plainDay } from "@/lib/console-labels";
import type { Featured } from "@/components/games/hero";
import type { GameWithArt } from "@/components/games/game-card";
import type { Tick } from "@/components/games/ticker";
import { ago, centsToDollars, endsIn } from "@/lib/format";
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
export function claimDates(ps: { from: string | null; until: string | null }): string | null {
  const f = (d: string) => new Date(`${d}T00:00:00Z`).toLocaleDateString("en-GB", { day: "numeric", month: "long", timeZone: "UTC" });
  if (ps.from && ps.until) return `${f(ps.from)} to ${f(ps.until)}`;
  return ps.until ? `until ${f(ps.until)}` : ps.from ? `from ${f(ps.from)}` : null;
}

// ---- The Console page (contract v8)

export type ConsoleView = {
  status: ConsoleStatus | null;
  leaving: Leaving[];
  ps: { tier: string; heading: string; note: string | null; entries: ConsoleEntry[] }[];
  psItems: ConsoleEntry[];
  psDeals: DealWithArt[];
  freePlay: { heading: string; note: string; url: string | null; backupUrl: string | null; entries: ConsoleEntry[] } | null;
  coming: ConsoleEntry[];
  added: ConsoleEntry[];
  xboxItems: ConsoleEntry[];
  xboxDeals: DealWithArt[];
  switchItems: ConsoleEntry[];
};

const TIER_NAMES: Record<string, string> = { essential: "PS Plus Essential", extra: "PS Plus Extra", premium: "PS Plus Premium" };

function consoleItems(items: Console["xbox"]["items"]): Promise<ConsoleEntry[]> {
  return Promise.all(
    items.map(async (i) => ({
      key: i.id,
      title: i.title,
      art: await sharpArt([i.image], CARD_WIDTH),
      meta: i.platforms.join(", ") || null,
      description: null,
      access: i.access,
      item: true,
      url: i.url,
      store: "GamerPower" as const,
      emoji: null,
    })),
  );
}

/** Cover tiles are 112 px wide, portrait. */
const TILE_WIDTH = 112;

/** What a visitor calls each source; the rest show the bot's own label. */
const SOURCE_NAMES: [RegExp, string][] = [
  [/^ps_plus$/, "PS Plus info"],
  [/^game_pass_/, "Game Pass info"],
  [/^xbox_wire$/, "Game Pass dates"],
  [/^(free_play_days|pure_xbox)$/, "Free Play Days info"],
  [/^gamerpower_console$/, "In-game items"],
  [/^deals_playstation$/, "PlayStation deals"],
  [/^deals_xbox$/, "Xbox deals"],
];

export type ConsoleStatus = {
  /** "Updated 5 min ago". */
  updated: string;
  /** One plain notice per source that is behind: "Game Pass info last checked 14 h ago". */
  behind: string[];
};

/** The Console page's status: when it was updated, and a notice for each source that is behind. Never "sources ok". */
export function consoleStatus(c: Pick<Console, "updatedAt" | "sources">, now: number): ConsoleStatus | null {
  if (!c.updatedAt) return null;
  const oldest = new Map<string, number | null>();
  for (const src of c.sources.filter((x) => x.stale)) {
    const name = SOURCE_NAMES.find(([id]) => id.test(src.id))?.[1] ?? src.label;
    const at = src.updatedAt ? Date.parse(src.updatedAt) : null;
    const seen = oldest.get(name);
    oldest.set(name, seen === undefined ? at : seen === null || at === null ? null : Math.min(seen, at));
  }
  const behind = [...oldest].map(([name, at]) => (at === null ? `${name} has not been checked yet` : `${name} last checked ${ago(at, now)}`));
  return { updated: `Updated ${ago(Date.parse(c.updatedAt), now)}`, behind };
}

/** Everything the Console page shows, with art chosen to be sharp in a card. */
export async function consoleView(c: Console, now: number): Promise<ConsoleView> {
  const gp = c.xbox.gamePass;
  const shelf = async (g: { id: string; title: string; image: string | null; url: string; access: Console["xbox"]["items"][number]["access"] }, meta: string | null, line: string | null): Promise<ConsoleEntry> => ({
    key: g.id,
    title: g.title,
    art: await sharpArt([g.image], CARD_WIDTH),
    meta,
    description: null,
    access: g.access,
    line,
    url: g.url,
    store: "Xbox store",
    emoji: emoji("xbox"),
  });
  const fpd = c.xbox.freePlayDays;
  return {
    status: consoleStatus(c, now),
    leaving: await Promise.all(
      gp.leaving.map(async (g) => ({ id: g.id, title: g.title, url: g.url, leavingOn: g.leavingOn, art: await sharpArt([g.cover, g.image], TILE_WIDTH, 2 / 3) })),
    ),
    ps: await Promise.all(
      c.playstation.psPlus.map(async (t) => ({
        tier: t.tier,
        heading: `${TIER_NAMES[t.tier]}, ${t.month}`,
        note: t.tier === "essential" ? (claimDates(t) ? `Claim ${claimDates(t)}` : null) : t.from ? `In the catalog from ${plainDay(t.from)}` : null,
        entries: await Promise.all(
          t.games.map(async (g, n) => ({
            key: `${t.tier}:${n}:${g.name}`,
            title: g.name,
            art: await sharpArt([g.image], CARD_WIDTH),
            meta: g.platforms.join(", ") || null,
            description: g.description,
            access: g.access,
            // Essential's monthly games are claimed by a day; catalog games stay while they are in the catalog.
            line: t.tier === "essential" && t.until ? `Until ${plainDay(t.until)}` : null,
            url: g.url,
            store: "PlayStation Store" as const,
            emoji: emoji("playstation"),
          })),
        ),
      })),
    ),
    psItems: await consoleItems(c.playstation.items),
    psDeals: await dealsWithArt(c.playstation.deals),
    freePlay: fpd
      ? {
          heading: `Free Play Days, ${plainDay(fpd.from)} to ${plainDay(fpd.until)}`,
          note: fpd.games.length > 0 ? "Play for a few days, then the game locks again unless you buy it." : "Xbox hasn't posted this week's list yet. The roundup has the games.",
          url: fpd.url,
          backupUrl: fpd.backupUrl,
          entries: await Promise.all(
            fpd.games.map(async (g) => ({
            key: g.title,
            title: g.title,
            art: await sharpArt([g.image], CARD_WIDTH),
            meta: null,
            description: null,
            access: g.access,
            exact: g.endsAtExact,
            url: g.url,
            store: g.url?.includes("xbox.com/en-US/games/store") ? ("Xbox store" as const) : fpd.url?.includes("news.xbox.com") ? ("Xbox Wire" as const) : ("Pure Xbox" as const),
            emoji: emoji("xbox"),
          })),
          ),
        }
      : null,
    coming: await Promise.all(gp.coming.map((g) => shelf(g, g.genre, g.comingOn ? `From ${plainDay(g.comingOn)}` : "Date not announced"))),
    added: await Promise.all(gp.added.map((g) => shelf(g, g.genre, g.addedAt ? `Added ${plainDay(g.addedAt.slice(0, 10))}` : null))),
    xboxItems: await consoleItems(c.xbox.items),
    xboxDeals: await dealsWithArt(c.xbox.deals),
    switchItems: await consoleItems(c.switch.items),
  };
}
