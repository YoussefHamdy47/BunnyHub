"use client";

import { useMemo, useState, type ReactNode } from "react";
import { dollarsToCents } from "@/lib/format";
import { cn } from "@/lib/utils";
import { DealCard, type DealWithArt } from "./deal-card";
import { GameCard, type GameWithArt } from "./game-card";
import { StoreMark } from "./store-mark";

type Store = { id: string; name: string; emoji: string | null };
type Sort<T> = { id: string; label: string; compare: (a: T, b: T) => number };

const ends = (at: string | null) => (at ? Date.parse(at) : Number.POSITIVE_INFINITY);

const FREE_SORTS: Sort<GameWithArt>[] = [
  { id: "popular", label: "Most popular", compare: () => 0 },
  { id: "ending", label: "Ending soonest", compare: (a, b) => ends(a.game.endsAt) - ends(b.game.endsAt) },
  { id: "value", label: "Highest value", compare: (a, b) => (dollarsToCents(b.game.worth) ?? -1) - (dollarsToCents(a.game.worth) ?? -1) },
];
const DEAL_SORTS: Sort<DealWithArt>[] = [
  { id: "best", label: "Best deals", compare: () => 0 },
  { id: "popular", label: "Most popular", compare: (a, b) => (b.deal.popularity ?? -1) - (a.deal.popularity ?? -1) },
  { id: "off", label: "Biggest discount", compare: (a, b) => b.deal.percentOff - a.deal.percentOff },
  { id: "price", label: "Lowest price", compare: (a, b) => a.deal.priceCents - b.deal.priceCents },
];

export function FreeGamesBrowser({ items, now }: { items: GameWithArt[]; now: number }) {
  return <Browser items={items} store={(i) => i.game.store} sorts={FREE_SORTS} id={(i) => i.game.id} card={(i, first) => <GameCard item={i} now={now} priority={first} />} noun="games" />;
}

export function DealsBrowser({ items, now }: { items: DealWithArt[]; now: number }) {
  return (
    <Browser
      items={items}
      store={(i) => ({ ...i.deal.store, emoji: i.emoji })}
      sorts={DEAL_SORTS}
      id={(i) => i.deal.id}
      card={(i, first) => <DealCard item={i} now={now} priority={first} />}
      noun="deals"
    />
  );
}

/** One grid, filtered by store and sorted; the first sort is the order the bot sends. */
function Browser<T>({ items, store, sorts, id, card, noun }: { items: T[]; store: (t: T) => Store; sorts: Sort<T>[]; id: (t: T) => string; card: (t: T, first: boolean) => ReactNode; noun: string }) {
  const [chosen, setChosen] = useState<string | null>(null);
  const [sort, setSort] = useState(sorts[0]!.id);
  const stores = useMemo(() => {
    const out = new Map<string, Store & { count: number }>();
    for (const i of items) {
      const s = store(i);
      out.set(s.id, { ...s, count: (out.get(s.id)?.count ?? 0) + 1 });
    }
    return [...out.values()].sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
  }, [items, store]);
  const shown = useMemo(() => {
    const list = chosen ? items.filter((i) => store(i).id === chosen) : [...items];
    return list.sort(sorts.find((s) => s.id === sort)!.compare);
  }, [items, chosen, sort, sorts, store]);

  return (
    <>
      <div className="sticky top-16 z-30 -mx-4 mb-6 bg-background/80 px-4 backdrop-blur-xl sm:-mx-6 sm:px-6">
        <div className="flex items-center gap-3 border-b py-3">
          <div className="scroll-row flex flex-1 gap-2 overflow-x-auto py-1 pb-2" role="group" aria-label="Filter by store">
            <Chip on={chosen === null} onClick={() => setChosen(null)}>
              All <span className="opacity-60">{items.length}</span>
            </Chip>
            {stores.map((s) => (
              <Chip key={s.id} on={chosen === s.id} onClick={() => setChosen(chosen === s.id ? null : s.id)}>
                <StoreMark name={s.name} emoji={s.emoji} size={16} />
                <span className="opacity-60">{s.count}</span>
              </Chip>
            ))}
          </div>
          <label className="flex shrink-0 items-center gap-2 text-sm text-muted-foreground">
            <span className="max-sm:sr-only">Sort</span>
            <select value={sort} onChange={(e) => setSort(e.target.value)} className="h-9 max-w-36 rounded-md border border-border-strong bg-surface px-2 font-medium text-foreground">
              {sorts.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.label}
                </option>
              ))}
            </select>
          </label>
        </div>
      </div>
      <p className="sr-only" aria-live="polite">{`${shown.length} ${noun} shown`}</p>
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
        {shown.map((i, n) => (
          <div key={id(i)} className="contents">
            {card(i, n < 4)}
          </div>
        ))}
      </div>
    </>
  );
}

function Chip({ on, onClick, children }: { on: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button type="button" onClick={onClick} aria-pressed={on} className={cn("key font-cond inline-flex h-9 shrink-0 items-center gap-2 rounded-md px-3 text-base font-semibold", on && "key-primary text-primary-foreground")}>
      {children}
    </button>
  );
}
