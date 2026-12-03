import "server-only";
import { pickDeals, pickSamples, typePreviews, type DealSamples, type Sample } from "@/lib/sample";
import { launcherEmoji, SECTION_IDS } from "@/lib/settings";
import { deals, freeGames } from "./public-data";
import { exampleReference } from "./views";

/** Games and deals for the panels' previews, from the same kept lists the public pages use. Never holds up the settings. */
export async function samples(): Promise<{ samples: Record<string, Sample>; deals: DealSamples | null }> {
  const [games, deal] = await Promise.all([freeGames().catch(() => null), deals().catch(() => null)]);
  return { samples: games ? pickSamples(games.data.games, exampleReference) : {}, deals: deal ? pickDeals(deal.data) : null };
}

/** A DM for each type: a game that is free now, or an example. */
export async function typeSamples(now: number): Promise<Record<string, Sample>> {
  const games = await freeGames().catch(() => null);
  return typePreviews(games?.data.games ?? [], now, exampleReference, SECTION_IDS, launcherEmoji);
}
