import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { IncludedCard } from "@/components/games/console-cards";
import { Empty, PageHead } from "@/components/site/page-head";
import { consoleNews, countView } from "@/server/public-data";
import { claimDates, gamePassGames, psPlusGames } from "@/server/views";

export const metadata: Metadata = {
  title: "Game Pass and PS Plus",
  description: "This month's PS Plus games and the games Xbox Game Pass added recently.",
};

export default async function ConsolePage({ searchParams }: PageProps<"/game-pass-ps-plus">) {
  countView("/game-pass-ps-plus", (await searchParams).ref);
  const news = await consoleNews();
  const [ps, gp] = news ? await Promise.all([psPlusGames(news.data), gamePassGames(news.data)]) : [[], []];
  const dates = news?.data.psPlus ? claimDates(news.data.psPlus) : null;
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Game Pass & PS Plus">These games come with a subscription.</PageHead>
      {!news && <BotUnavailable what="This list" />}
      {news && (
        <>
          <section aria-labelledby="psplus">
            <h2 id="psplus" className="heading text-3xl">
              PS Plus{news.data.psPlus ? `, ${news.data.psPlus.month}` : ""}
            </h2>
            {dates && <p className="mt-2 text-muted-foreground">Claim {dates}</p>}
            <div className="mt-5 grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
              {ps.map((i) => (
                <IncludedCard key={i.id} item={i} />
              ))}
            </div>
            {ps.length === 0 && <Empty>{news.data.loading ? "Still loading. Try again in a minute." : "This month's games haven't been announced yet."}</Empty>}
          </section>
          <section aria-labelledby="gamepass" className="mt-16">
            <h2 id="gamepass" className="heading text-3xl">
              Xbox Game Pass
            </h2>
            <p className="mt-2 text-muted-foreground">Added in the last 30 days</p>
            <div className="mt-5 grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
              {gp.map((i) => (
                <IncludedCard key={i.id} item={i} />
              ))}
            </div>
            {gp.length === 0 && <Empty>{news.data.loading ? "Still loading. Try again in a minute." : "No new games in the last 30 days."}</Empty>}
          </section>
        </>
      )}
    </div>
  );
}
