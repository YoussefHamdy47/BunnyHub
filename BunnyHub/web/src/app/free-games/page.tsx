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
    <div className="mx-auto max-w-6xl px-4 pt-10 sm:px-6 md:pt-14">
      <header className="flex flex-col gap-4 md:flex-row md:items-end md:justify-between">
        <div>
          <h1 className="font-display-wide text-title sm:text-5xl">Free games</h1>
          <p className="mt-2 text-muted-foreground">
            {games.length > 0 ? `${games.length} games free to keep right now, across ${groups.length} stores.` : "Games free to keep right now."}
          </p>
        </div>
        {updatedAt && <p className="text-xs text-muted-foreground">Checked {ago(updatedAt, now)}</p>}
      </header>

      {groups.length > 1 && (
        <nav aria-label="Stores" className="scroll-row -mx-4 mt-6 flex gap-2 overflow-x-auto px-4 sm:mx-0 sm:flex-wrap sm:px-0">
          {groups.map((g) => (
            <a key={g.id} href={`#store-${g.id}`} className="inline-flex shrink-0 items-center gap-2 rounded-full border bg-surface px-3 py-1.5 text-sm font-semibold hover:border-border-strong hover:bg-surface-2">
              <StoreMark name={g.name} emoji={g.emoji} size={16} />
              <span className="text-muted-foreground">{g.games.length}</span>
            </a>
          ))}
        </nav>
      )}

      <div className="mt-10 space-y-14">
        {!free && <BotUnavailable what="The free games list" />}
        {free && games.length === 0 && (
          <p className="rounded-lg border border-dashed p-10 text-center text-muted-foreground">
            {free.data.loading ? "The first check of the stores is still running. Try again in a minute." : "Nothing is free right now. Check back soon."}
          </p>
        )}
        {groups.map((group, i) => (
          <section key={group.id} id={`store-${group.id}`} aria-labelledby={`h-${group.id}`}>
            <h2 id={`h-${group.id}`} className="mb-5 flex items-center gap-3 text-xl font-bold">
              <StoreMark name={group.name} emoji={group.emoji} size={24} />
              <span className="text-sm font-semibold text-muted-foreground">{group.games.length}</span>
            </h2>
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
              {group.games.map((g, j) => (
                <GameCard key={g.id} game={g} now={now} priority={i === 0 && j < 3} />
              ))}
            </div>
          </section>
        ))}
      </div>
    </div>
  );
}
