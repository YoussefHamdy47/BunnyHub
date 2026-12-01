import { Clock, ExternalLink } from "lucide-react";
import { Button } from "@/components/ui/button";
import { endsIn, timeLeft } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { FreeGame } from "@/server/bot-api/schemas";
import { GameArt } from "./game-art";
import { StoreMark } from "./store-mark";

/**
 * One free game, mirroring the bot's Discord card: art, store, title, worth, time left and Claim.
 * The store and the time left sit on the art like stickers; the price and Claim share the bottom row.
 * Works in server and client components (no server imports).
 */
export function GameCard({ game, now, priority, className }: { game: FreeGame; now: number; priority?: boolean; className?: string }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  const left = timeLeft(game.endsAt, now);
  const meta = [...(game.platforms && (game.section === "console" || game.section === "mobile") ? [game.platforms] : []), ...game.genres];
  return (
    <article
      className={cn(
        "edge group relative flex flex-col overflow-hidden rounded-lg border bg-surface transition duration-200 hover:-translate-y-0.5 hover:border-border-strong hover:shadow-xl hover:shadow-black/20",
        className,
      )}
    >
      <div className="relative">
        <GameArt title={game.title} image={game.image} horror={game.horror} priority={priority} className="aspect-[16/9]" sizes="(min-width: 1280px) 300px, (min-width: 1024px) 33vw, (min-width: 640px) 50vw, 100vw" />
        <div className="pointer-events-none absolute inset-x-0 top-0 flex items-start justify-between gap-2 p-2">
          <StoreMark name={game.store.name} emoji={game.store.emoji} size={14} className="label max-w-[70%] rounded-sm bg-black/75 px-1.5 py-1 text-[0.7rem] leading-none text-white backdrop-blur-sm" />
        </div>
        {left && (
          <span
            className={cn(
              "label pointer-events-none absolute right-2 bottom-2 inline-flex items-center gap-1 rounded-sm px-1.5 py-1 text-[0.7rem] leading-none backdrop-blur-sm",
              ends.soon ? "bg-primary text-primary-foreground" : "bg-black/75 text-white",
            )}
            title={ends.text}
          >
            <Clock className="size-3" aria-hidden />
            <span className="sr-only">{ends.text}</span>
            <span aria-hidden>{left}</span>
          </span>
        )}
      </div>
      <div className="flex flex-1 flex-col p-4">
        <h3 className="font-cond line-clamp-2 text-[1.35rem] leading-[1.1] font-bold">{game.title}</h3>
        {meta.length > 0 && <p className="mt-1.5 truncate text-sm text-muted-foreground">{meta.join(" · ")}</p>}
        <div className="mt-auto flex items-center justify-between gap-3 pt-4">
          <div className="leading-none">
            <span className="font-cond text-[1.75rem] font-extrabold text-primary-text uppercase">Free</span>
            {game.worth ? <s className="ml-2 text-sm text-muted-foreground">{game.worth}</s> : !left && <span className="ml-2 text-xs text-muted-foreground">{ends.text}</span>}
          </div>
          {game.claimUrl && (
            <Button asChild>
              <a href={game.claimUrl} rel="noopener noreferrer nofollow" target="_blank" aria-label={`Claim ${game.title} on ${game.store.name} (opens the store)`}>
                Claim <ExternalLink />
              </a>
            </Button>
          )}
        </div>
      </div>
    </article>
  );
}
