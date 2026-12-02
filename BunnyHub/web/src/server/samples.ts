import "server-only";
import { pickDeals, pickSamples, type DealSamples, type Sample } from "@/lib/sample";
import { deals, freeGames } from "./public-data";
import { exampleReference } from "./views";

/** Games and deals for the panels' previews, from the same kept lists the public pages use. Never holds up the settings. */
export async function samples(): Promise<{ samples: Record<string, Sample>; deals: DealSamples | null }> {
  const [games, deal] = await Promise.all([freeGames().catch(() => null), deals().catch(() => null)]);
  return { samples: games ? pickSamples(games.data.games, exampleReference) : {}, deals: deal ? pickDeals(deal.data) : null };
}
