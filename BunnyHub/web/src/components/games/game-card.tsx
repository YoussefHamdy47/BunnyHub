import { ExternalLink } from "lucide-react";
import { Button } from "@/components/ui/button";
import { endsIn } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { FreeGame } from "@/server/bot-api/schemas";
import { GameArt } from "./game-art";
import { StoreMark } from "./store-mark";

/**
 * One free game, mirroring the bot's Discord card: art, store, title, worth, time left and Claim.
 * The store sits on the art like a sticker; price and time left share the bottom rail with Claim.
 */
export function GameCard({ game, now, priority, className }: { game: FreeGame; now: number; priority?: boolean; className?: string }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  const showPlatforms = game.platforms && (game.section === "console" || game.section === "mobile");
  return (
    <article className={cn("group flex flex-col overflow-hidden rounded-lg border bg-surface transition-colors hover:border-border-strong", className)}>
      <div className="relative">
        <GameArt title={game.title} image={game.image} horror={game.horror} priority={priority} className="aspect-[16/9]" sizes="(min-width: 1280px) 400px, (min-width: 640px) 50vw, 100vw" />
        <StoreMark name={game.store.name} emoji={game.store.emoji} size={14} className="label pointer-events-none absolute top-2 left-2 max-w-[70%] rounded-sm bg-black/75 px-1.5 py-0.5 text-[0.7rem] text-white" />
        {ends.soon && (
          <span className="label pointer-events-none absolute top-2 right-2 rounded-sm bg-primary px-1.5 py-0.5 text-[0.7rem] text-primary-foreground">Ending soon</span>
        )}
      </div>
      <div className="flex flex-1 flex-col px-3 pt-2.5 pb-3">
        <h3 className="font-cond line-clamp-2 text-xl leading-tight font-bold">{game.title}</h3>
        {(game.genres.length > 0 || showPlatforms) && (
          <p className="mt-1 truncate text-sm text-muted-foreground">{[...(showPlatforms ? [game.platforms] : []), ...game.genres].join(" · ")}</p>
        )}
        <div className="mt-auto pt-3">
          <div className="flex items-end justify-between gap-3 border-t pt-2.5">
          <div className="min-w-0 leading-none">
            <p className="flex items-baseline gap-2">
              <span className="font-cond text-2xl font-extrabold text-primary-text uppercase">Free</span>
              {game.worth && <s className="text-sm text-muted-foreground">{game.worth}</s>}
            </p>
            <p className={cn("mt-1 text-xs", ends.soon ? "font-semibold text-foreground" : "text-muted-foreground")}>{ends.text}</p>
          </div>
          {game.claimUrl && (
            <Button asChild size="sm">
              <a href={game.claimUrl} rel="noopener noreferrer nofollow" target="_blank" aria-label={`Claim ${game.title} on ${game.store.name} (opens the store)`}>
                Claim <ExternalLink />
              </a>
            </Button>
          )}
          </div>
        </div>
      </div>
    </article>
  );
}
