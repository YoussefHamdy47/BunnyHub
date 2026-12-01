import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { GameCard } from "@/components/games/game-card";
import { StoreMark } from "@/components/games/store-mark";
import { ago } from "@/lib/format";
import type { FreeGame } from "@/server/bot-api/schemas";
import { countView, freeGames, renderTime } from "@/server/public-data";

export const metadata: Metadata = {
  title: "Free games right now",
  description: "Every game you can claim for free today, from Epic, Steam, GOG, PlayStation, Xbox and more.",
};

type Group = { id: string; name: string; emoji: string | null; games: FreeGame[] };

function byStore(games: FreeGame[]): Group[] {
  const groups = new Map<string, Group>();
  for (const g of games) {
    const group = groups.get(g.store.id) ?? { id: g.store.id, name: g.store.name, emoji: g.store.emoji, games: [] };
    group.games.push(g);
    groups.set(g.store.id, group);
  }
  return [...groups.values()];
}

export default async function FreeGamesPage({ searchParams }: PageProps<"/free-games">) {
  countView("/free-games", (await searchParams).ref);
  const free = await freeGames();
  const now = renderTime();
  const games = free?.data.games ?? [];
  const groups = byStore(games);
  const updatedAt = free?.data.updatedAt ? Date.parse(free.data.updatedAt) : null;

  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <header className="flex flex-wrap items-end justify-between gap-x-6 gap-y-2 pt-8 pb-5">
        <div>
          <h1 className="font-cond text-5xl leading-none font-extrabold uppercase sm:text-6xl">Free games</h1>
          <p className="mt-2 text-muted-foreground">
            {games.length > 0 ? `${games.length} games you can claim and keep, from ${groups.length} stores.` : "Games you can claim and keep."}
          </p>
        </div>
        {updatedAt && <p className="label text-muted-foreground">Checked {ago(updatedAt, now)}</p>}
      </header>

      {groups.length > 1 && (
        <nav aria-label="Stores" className="sticky top-14 z-30 -mx-4 border-y bg-background/95 px-4 backdrop-blur-sm sm:-mx-6 sm:px-6">
          <div className="scroll-row flex gap-1 overflow-x-auto py-2">
            {groups.map((g) => (
              <a key={g.id} href={`#store-${g.id}`} className="label inline-flex shrink-0 items-center gap-2 rounded-sm px-2.5 py-1.5 hover:bg-surface-2">
                <StoreMark name={g.name} emoji={g.emoji} size={16} />
                <span className="text-muted-foreground">{g.games.length}</span>
              </a>
            ))}
          </div>
        </nav>
      )}

      <div className="mt-8 space-y-12">
        {!free && <BotUnavailable what="The free games list" />}
        {free && games.length === 0 && (
          <p className="rounded-lg border border-dashed p-10 text-center text-muted-foreground">
            {free.data.loading ? "The first check of the stores is still running. Try again in a minute." : "Nothing is free right now. Check back soon."}
          </p>
        )}
        {groups.map((group, i) => (
          <section key={group.id} id={`store-${group.id}`} aria-labelledby={`h-${group.id}`}>
            <h2 id={`h-${group.id}`} className="font-cond mb-4 flex items-center gap-2 border-b pb-2 text-2xl font-extrabold uppercase">
              <StoreMark name={group.name} emoji={group.emoji} size={22} />
              <span className="text-muted-foreground">{group.games.length}</span>
            </h2>
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
              {group.games.map((g, j) => (
                <GameCard key={g.id} game={g} now={now} priority={i === 0 && j < 4} />
              ))}
            </div>
          </section>
        ))}
      </div>
    </div>
  );
}
