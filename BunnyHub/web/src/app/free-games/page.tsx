import { BellRing } from "lucide-react";
import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { FreeGamesBrowser } from "@/components/games/browser";
import { Empty, PageHead } from "@/components/site/page-head";
import { LinkButton } from "@/components/ui/link-button";
import { ago, centsToDollars, dollarsToCents } from "@/lib/format";
import { hostConfig } from "@/lib/hosts";
import { countView, freeGames, renderTime } from "@/server/public-data";
import { withArt } from "@/server/views";

export const metadata: Metadata = {
  title: "Free games right now",
  description: "Every game you can claim for free today, from Epic, Steam, GOG, PlayStation, Xbox and more.",
};

export default async function FreeGamesPage({ searchParams }: PageProps<"/free-games">) {
  countView("/free-games", (await searchParams).ref);
  const free = await freeGames();
  const now = renderTime();
  const games = free?.data.games ?? [];
  const items = await withArt(games);
  const updatedAt = free?.data.updatedAt ? Date.parse(free.data.updatedAt) : null;
  const total = games.reduce((sum, g) => sum + (dollarsToCents(g.worth) ?? 0), 0);

  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Free games">
        {games.length > 0 && `${games.length} ${games.length === 1 ? "game" : "games"}${total > 0 ? ` worth ${centsToDollars(total)}` : ""}${updatedAt ? `, checked ${ago(updatedAt, now)}` : ""}`}
      </PageHead>
      <div className="-mt-1 mb-6">
        <LinkButton href={`${hostConfig().dashboardUrl.origin}/account/alerts`} variant="secondary" icon={<BellRing className="size-4" aria-hidden />}>
          Get these in a DM
        </LinkButton>
      </div>
      {!free && <BotUnavailable what="The free games list" />}
      {free && games.length === 0 && <Empty>{free.data.loading ? "The first check of the stores is still running. Try again in a minute." : "Nothing is free right now. Check back soon."}</Empty>}
      {items.length > 0 && <FreeGamesBrowser items={items} now={now} />}
    </div>
  );
}
