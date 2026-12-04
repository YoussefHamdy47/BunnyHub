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
  url: string | null;
  store: "PlayStation Store" | "Xbox store" | "Xbox Wire" | "Pure Xbox" | "GamerPower";
  emoji: string | null;
};

export function ConsoleCard({ entry }: { entry: ConsoleEntry }) {
  const label = consoleLabel(entry.access, { item: entry.item, exact: entry.exact });
  return (
    <article className={CARD}>
      <GameArt title={entry.title} art={entry.art} className="aspect-[16/9]" sizes={CARD_SIZES} />
      <div className="flex flex-1 flex-col p-4">
        <h3 className="heading line-clamp-2 text-[1.4rem] leading-[1.1]">{entry.title}</h3>
        {entry.meta && <p className="mt-1.5 truncate text-sm text-muted-foreground">{entry.meta}</p>}
        {entry.description && <p className="mt-2 line-clamp-3 text-sm leading-relaxed text-muted-foreground">{entry.description}</p>}
        <div className="mt-auto flex items-end justify-between gap-3 pt-4">
          <p className="min-w-0 leading-tight">
            <span className={cn(CHIP, "inline-block bg-surface-2 whitespace-normal")}>{label.text}</span>
            {label.sub && <span className="mt-1.5 block text-sm text-muted-foreground">{label.sub}</span>}
          </p>
          {entry.url && (
            <LinkButton href={entry.url} newTab variant="secondary" icon={<StoreIcon emoji={entry.emoji} />} label={`${entry.title} on ${entry.store} (opens a new tab)`}>
              View
            </LinkButton>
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

export type Leaving = { id: string; title: string; url: string; leavingOn: string | null };

/**
 * Game Pass "Leaving soon", grouped by day, at the top of the page: the soonest first, then the games whose day Xbox
 * hasn't given (exact title matches only) under "Leaving soon".
 */
export function LeavingSoon({ games }: { games: Leaving[] }) {
  const days = new Map<string, Leaving[]>();
  for (const g of games) {
    const key = g.leavingOn ?? "";
    days.set(key, [...(days.get(key) ?? []), g]);
  }
  const order = [...days.keys()].sort((a, b) => (a === "" ? 1 : b === "" ? -1 : a.localeCompare(b)));
  return (
    <section aria-labelledby="leaving" className="rounded-lg border bg-surface p-5">
      <h2 id="leaving" className="heading text-2xl">
        Leaving Game Pass soon
      </h2>
      <dl className="mt-3 grid gap-x-6 gap-y-3 sm:grid-cols-[10rem_1fr]">
        {order.map((day) => (
          <div key={day || "soon"} className="contents">
            <dt className="font-semibold">{day ? `Leaving ${plainDay(day)}` : "Leaving soon"}</dt>
            <dd className="text-muted-foreground">
              {days.get(day)!.map((g, i) => (
                <span key={g.id}>
                  {i > 0 && ", "}
                  <a href={g.url} target="_blank" rel="noopener noreferrer" className="text-foreground underline-offset-4 hover:underline">
                    {g.title}
                  </a>
                </span>
              ))}
            </dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

/** A platform's part of the page. */
export function Platform({ id, title, children }: { id: string; title: string; children: React.ReactNode }) {
  return (
    <section aria-labelledby={id} className="mt-16 border-t pt-10">
      <h2 id={id} className="heading text-4xl">
        {title}
      </h2>
      {children}
    </section>
  );
}
