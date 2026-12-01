import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { FreeGamesBrowser } from "@/components/games/free-games-browser";
import { ago, centsToDollars, dollarsToCents, endsIn } from "@/lib/format";
import { countView, freeGames, renderTime } from "@/server/public-data";

export const metadata: Metadata = {
  title: "Free games right now",
  description: "Every game you can claim for free today, from Epic, Steam, GOG, PlayStation, Xbox and more.",
};

export default async function FreeGamesPage({ searchParams }: PageProps<"/free-games">) {
  countView("/free-games", (await searchParams).ref);
  const free = await freeGames();
  const now = renderTime();
  const games = free?.data.games ?? [];
  const updatedAt = free?.data.updatedAt ? Date.parse(free.data.updatedAt) : null;
  const total = games.reduce((sum, g) => sum + (dollarsToCents(g.worth) ?? 0), 0);
  const next = games.filter((g) => g.endsAt).sort((a, b) => Date.parse(a.endsAt!) - Date.parse(b.endsAt!))[0];

  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <header className="pt-10 pb-6 md:pt-14">
        <h1 className="font-cond text-6xl leading-[0.9] font-extrabold uppercase sm:text-7xl">Free games</h1>
        {games.length > 0 && (
          <dl className="mt-5 flex flex-wrap gap-x-8 gap-y-3">
            <Fact term="Free right now" value={String(games.length)} />
            {total > 0 && <Fact term="Worth together" value={centsToDollars(total)} />}
            {next && <Fact term="Next to end" value={endsIn(next.endsAt, next.endEstimated, now).text.replace(/^Ends in /, "")} detail={next.title} />}
            {updatedAt && <Fact term="Stores checked" value={ago(updatedAt, now)} />}
          </dl>
        )}
      </header>

      {!free && <BotUnavailable what="The free games list" />}
      {free && games.length === 0 && (
        <p className="rounded-lg border border-dashed p-10 text-center text-muted-foreground">
          {free.data.loading ? "The first check of the stores is still running. Try again in a minute." : "Nothing is free right now. Check back soon."}
        </p>
      )}
      {games.length > 0 && <FreeGamesBrowser games={games} now={now} />}
    </div>
  );
}

function Fact({ term, value, detail }: { term: string; value: string; detail?: string }) {
  return (
    <div className="min-w-0">
      <dt className="label text-muted-foreground">{term}</dt>
      <dd className="font-cond text-3xl font-extrabold" title={detail}>
        {value}
      </dd>
    </div>
  );
}
