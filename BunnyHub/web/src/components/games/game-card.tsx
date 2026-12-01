import { Clock, ExternalLink } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { endsIn } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { FreeGame } from "@/server/bot-api/schemas";
import { GameArt } from "./game-art";
import { StoreMark } from "./store-mark";

/**
 * One free game, mirroring the bot's Discord card: art, title, store, worth, ends-in and Claim as the main button.
 * Price, "free" and the time left are what the eye lands on.
 */
export function GameCard({ game, now, priority, className }: { game: FreeGame; now: number; priority?: boolean; className?: string }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  return (
    <article className={cn("group flex flex-col overflow-hidden rounded-lg border bg-surface shadow-card transition-shadow hover:shadow-lift", className)}>
      <GameArt title={game.title} image={game.image} horror={game.horror} priority={priority} className="aspect-[16/9]" sizes="(min-width: 1024px) 360px, (min-width: 640px) 50vw, 100vw" />
      <div className="flex flex-1 flex-col gap-3 p-4">
        <div className="flex items-center justify-between gap-2 text-xs font-semibold text-muted-foreground">
          <StoreMark name={game.store.name} emoji={game.store.emoji} />
          {game.platforms && (game.section === "console" || game.section === "mobile") && <span className="shrink-0 truncate">{game.platforms}</span>}
        </div>
        <h3 className="line-clamp-2 text-base leading-snug font-bold">{game.title}</h3>
        {game.genres.length > 0 && (
          <div className="flex flex-wrap gap-1.5">
            {game.genres.map((g) => <Badge key={g}>{g}</Badge>)}
          </div>
        )}
        <div className="mt-auto flex items-end justify-between gap-3 pt-1">
          <div className="min-w-0">
            <div className="flex items-baseline gap-2">
              <span className="font-display text-xl text-primary-text">Free</span>
              {game.worth && <s className="text-sm text-muted-foreground">{game.worth}</s>}
            </div>
            <p className={cn("mt-0.5 flex items-center gap-1 text-xs", ends.soon ? "font-semibold text-foreground" : "text-muted-foreground")}>
              <Clock className="size-3.5" aria-hidden />
              {ends.text}
            </p>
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
    </article>
  );
}
