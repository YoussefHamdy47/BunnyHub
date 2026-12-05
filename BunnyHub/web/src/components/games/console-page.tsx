import { LinkButton } from "@/components/ui/link-button";
import { consoleLabel, plainDay } from "@/lib/console-labels";
import { cn } from "@/lib/utils";
import type { Access } from "@/server/bot-api/schemas";
import { GameArt, type Art } from "./game-art";
import { CARD, CARD_SIZES, CHIP } from "./game-card";
import { StoreIcon } from "./store-icon";

/**
 * One Console page entry (contract v8): a PS Plus or Game Pass game, a Free Play Days game or an in-game item. The
 * label comes from {@link consoleLabel}, so a membership is always named and nothing that needs one reads as free.
 * `line`: the date line under the label when the access has no end of its own ("From Tue 8 Dec").
 */
export type ConsoleEntry = {
  key: string;
  title: string;
  art: Art;
  meta: string | null;
  description: string | null;
  access: Access;
  item?: boolean;
  exact?: boolean;
  line?: string | null;
  url: string | null;
  store: "PlayStation Store" | "Xbox store" | "Xbox Wire" | "Pure Xbox" | "GamerPower";
  emoji: string | null;
};

/**
 * A card with art on top; without art, a compact card with no picture area (never an empty box, and the title
 * only once). The label never wraps inside its box: when the row is too narrow, the button moves under it.
 */
export function ConsoleCard({ entry }: { entry: ConsoleEntry }) {
  const label = consoleLabel(entry.access, { item: entry.item, exact: entry.exact, line: entry.line });
  return (
    <article className={CARD}>
      {entry.art && <GameArt title={entry.title} art={entry.art} className="aspect-[16/9]" sizes={CARD_SIZES} />}
      <div className="flex flex-1 flex-col p-4">
        <h3 className="heading line-clamp-2 text-[1.4rem] leading-[1.1]">{entry.title}</h3>
        {entry.meta && <p className="mt-1.5 truncate text-sm text-muted-foreground">{entry.meta}</p>}
        {entry.description && <p className="mt-2 line-clamp-3 text-sm leading-relaxed text-muted-foreground">{entry.description}</p>}
        {/* Pinned to the card's bottom. The button stays beside the label; the date line may take two lines, and
            always gets room for two, so the labels of one row line up. */}
        <div className="mt-auto flex items-end justify-between gap-3 pt-4">
          <div className="min-w-0 flex-1 leading-tight">
            <span className={cn(CHIP, "inline-block max-w-full truncate bg-surface-2 align-top whitespace-nowrap")}>{label.text}</span>
            {label.sub && <span className="mt-1.5 line-clamp-2 block min-h-[2lh] text-sm text-muted-foreground">{label.sub}</span>}
          </div>
          {entry.url && (
            <div className="shrink-0">
              <LinkButton href={entry.url} newTab variant="secondary" icon={<StoreIcon emoji={entry.emoji} />} label={`${entry.title} on ${entry.store} (opens a new tab)`}>
                View
              </LinkButton>
            </div>
          )}
        </div>
      </div>
    </article>
  );
}

export function CardGrid({ entries }: { entries: ConsoleEntry[] }) {
  return (
    <div className="mt-5 grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
      {entries.map((e) => (
        <ConsoleCard key={e.key} entry={e} />
      ))}
    </div>
  );
}

/** A heading inside a console section, with one plain line under it. */
export function Shelf({ id, title, note, children }: { id: string; title: string; note?: string | null; children: React.ReactNode }) {
  return (
    <section aria-labelledby={id} className="mt-10">
      <h3 id={id} className="heading text-2xl">
        {title}
      </h3>
      {note && <p className="mt-1.5 text-muted-foreground">{note}</p>}
      {children}
    </section>
  );
}

export type Leaving = { id: string; title: string; url: string; leavingOn: string | null; art: Art };

const TILE_SIZES = "112px";

/**
 * Game Pass "Leaving soon" at the top of the page: small cover tiles grouped by day, the soonest first, then the
 * games whose day Xbox hasn't given (exact title matches only) under "Leaving soon". One row that scrolls sideways
 * on a phone; the page itself never does.
 */
export function LeavingSoon({ games }: { games: Leaving[] }) {
  const days = new Map<string, Leaving[]>();
  for (const g of games) {
    const key = g.leavingOn ?? "";
    days.set(key, [...(days.get(key) ?? []), g]);
  }
  const order = [...days.keys()].sort((a, b) => (a === "" ? 1 : b === "" ? -1 : a.localeCompare(b)));
  return (
    <section aria-labelledby="leaving" className="rounded-lg border bg-surface py-5">
      <h2 id="leaving" className="heading px-5 text-2xl">
        Leaving Game Pass soon
      </h2>
      <div className="mt-4 flex snap-x snap-mandatory scroll-px-5 gap-8 overflow-x-auto overscroll-x-contain px-5 pb-2 [scrollbar-width:thin]" role="list">
        {order.map((day) => (
          <div key={day || "soon"} role="listitem" className="shrink-0 snap-start">
            <h3 className="sticky left-0 w-fit font-cond text-sm font-semibold tracking-wide text-muted-foreground uppercase">{day ? `Leaving ${plainDay(day)}` : "Leaving soon"}</h3>
            <ul className="mt-2 flex gap-3">
              {days.get(day)!.map((g) => (
                <li key={g.id} className="w-28 shrink-0">
                  <a href={g.url} target="_blank" rel="noopener noreferrer" className="group block focus-visible:outline-none" aria-label={`${g.title} on the Xbox store (opens a new tab)`}>
                    {g.art ? (
                      <>
                        <GameArt title={g.title} art={g.art} className="aspect-[2/3] rounded-md ring-1 ring-border group-hover:ring-border-strong group-focus-visible:ring-2 group-focus-visible:ring-ring" sizes={TILE_SIZES} />
                        <span className="mt-1.5 line-clamp-2 text-sm leading-tight group-hover:underline">{g.title}</span>
                      </>
                    ) : (
                      <span className="flex aspect-[2/3] items-end rounded-md bg-surface-2 p-2 text-sm leading-tight font-semibold ring-1 ring-border group-hover:ring-border-strong group-focus-visible:ring-2 group-focus-visible:ring-ring">
                        {g.title}
                      </span>
                    )}
                  </a>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </div>
    </section>
  );
}

/** A platform's part of the page; the jump tabs land on its heading. */
export function Platform({ id, title, children }: { id: string; title: string; children: React.ReactNode }) {
  return (
    <section id={id} aria-labelledby={`${id}-heading`} className="mt-16 scroll-mt-32 border-t pt-10">
      <h2 id={`${id}-heading`} className="heading text-4xl">
        {title}
      </h2>
      {children}
    </section>
  );
}
