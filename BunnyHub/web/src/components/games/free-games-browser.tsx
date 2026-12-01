"use client";

import { useMemo, useState } from "react";
import { dollarsToCents } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { FreeGame } from "@/server/bot-api/schemas";
import { GameCard } from "./game-card";
import { StoreMark } from "./store-mark";

type Sort = "ending" | "value";
type Store = { id: string; name: string; emoji: string | null; count: number };

function stores(games: FreeGame[]): Store[] {
  const out = new Map<string, Store>();
  for (const g of games) {
    const s = out.get(g.store.id) ?? { id: g.store.id, name: g.store.name, emoji: g.store.emoji, count: 0 };
    s.count++;
    out.set(g.store.id, s);
  }
  return [...out.values()].sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
}

function sorted(games: FreeGame[], sort: Sort): FreeGame[] {
  const end = (g: FreeGame) => (g.endsAt ? Date.parse(g.endsAt) : Number.POSITIVE_INFINITY);
  const worth = (g: FreeGame) => dollarsToCents(g.worth) ?? -1;
  return [...games].sort((a, b) => (sort === "ending" ? end(a) - end(b) || worth(b) - worth(a) : worth(b) - worth(a) || end(a) - end(b)));
}

/** Every free game in one grid, filtered by store and sorted by what ends first or what's worth most. */
export function FreeGamesBrowser({ games, now }: { games: FreeGame[]; now: number }) {
  const [store, setStore] = useState<string | null>(null);
  const [sort, setSort] = useState<Sort>("ending");
  const all = useMemo(() => stores(games), [games]);
  const shown = useMemo(() => sorted(store ? games.filter((g) => g.store.id === store) : games, sort), [games, store, sort]);

  return (
    <>
      <div className="sticky top-16 z-30 -mx-4 mb-6 border-y bg-background/85 px-4 backdrop-blur-md sm:-mx-6 sm:px-6">
        <div className="flex items-center gap-3 py-2.5">
          <div className="scroll-row flex flex-1 gap-1.5 overflow-x-auto" role="group" aria-label="Filter by store">
            <Chip on={store === null} onClick={() => setStore(null)}>
              All <span className="opacity-60">{games.length}</span>
            </Chip>
            {all.map((s) => (
              <Chip key={s.id} on={store === s.id} onClick={() => setStore(store === s.id ? null : s.id)}>
                <StoreMark name={s.name} emoji={s.emoji} size={15} />
                <span className="opacity-60">{s.count}</span>
              </Chip>
            ))}
          </div>
          <label className="label flex shrink-0 items-center gap-2 text-muted-foreground">
            <span className="max-sm:sr-only">Sort</span>
            <select
              value={sort}
              onChange={(e) => setSort(e.target.value as Sort)}
              className="label h-8 rounded-md border border-border-strong bg-surface px-2 text-foreground focus-visible:outline-2 focus-visible:outline-ring"
            >
              <option value="ending">Ending soonest</option>
              <option value="value">Highest value</option>
            </select>
          </label>
        </div>
      </div>
      <p className="sr-only" aria-live="polite">{`${shown.length} games shown`}</p>
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
        {shown.map((g, i) => (
          <GameCard key={g.id} game={g} now={now} priority={i < 4} />
        ))}
      </div>
    </>
  );
}

function Chip({ on, onClick, children }: { on: boolean; onClick: () => void; children: React.ReactNode }) {
  return (
    <button
      type="button"
      onClick={onClick}
      aria-pressed={on}
      className={cn(
        "label inline-flex h-8 shrink-0 items-center gap-2 rounded-md border px-3 transition-colors",
        on ? "border-foreground bg-foreground text-background" : "border-border-strong text-foreground hover:bg-surface-2",
      )}
    >
      {children}
    </button>
  );
}
