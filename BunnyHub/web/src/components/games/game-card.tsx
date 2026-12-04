import { Clock } from "lucide-react";
import Link from "next/link";
import { accessLabel, blurReason, isMature, pagePath, storeRel } from "@/lib/free-game";
import { LinkButton } from "@/components/ui/link-button";
import { endsIn, timeLeft } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { FreeGame } from "@/server/bot-api/schemas";
import { GameArt, type Art } from "./game-art";
import { StoreIcon } from "./store-icon";
import { StoreMark } from "./store-mark";

/** `also`: other stores the same game is free in, when one card stands for them all. */
export type GameWithArt = { game: FreeGame; art: Art; also?: string[] };

export const CARD =
  "edge group relative flex flex-col overflow-hidden rounded-lg border bg-surface transition duration-200 hover:-translate-y-0.5 hover:border-border-strong hover:shadow-xl hover:shadow-black/20";
export const CARD_SIZES = "(min-width: 1280px) 300px, (min-width: 1024px) 33vw, (min-width: 640px) 50vw, 100vw";
export const CHIP = "font-cond rounded-sm px-1.5 py-1 text-sm leading-none font-semibold backdrop-blur-sm";

/**
 * One free game, mirroring the bot's Discord card: art, store, title, worth, time left and Claim.
 * Works in server and client components (no server imports).
 */
export function GameCard({ item: { game, art, also = [] }, now, priority, className }: { item: GameWithArt; now: number; priority?: boolean; className?: string }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  const left = timeLeft(game.endsAt, now);
  const meta = [...(game.repeat ? ["Free again"] : []), ...(also.length > 0 ? [`Also on ${also.join(", ")}`] : []), ...(game.platforms && (game.section === "console" || game.section === "mobile") ? [game.platforms] : []), ...game.genres];
  const label = accessLabel(game);
  const page = pagePath(game);
  return (
    <article className={cn(CARD, className)}>
      <div className="relative">
        <GameArt title={game.title} art={art} horror={game.horror} blur={blurReason(game)} priority={priority} className="aspect-[16/9]" sizes={CARD_SIZES} />
        <StoreMark name={game.store.name} emoji={game.store.emoji} size={14} className={cn(CHIP, "pointer-events-none absolute top-2 left-2 z-20 max-w-[75%] bg-black/75 text-white")} />
        {isMature(game) && <span className={cn(CHIP, "pointer-events-none absolute top-2 right-2 z-20 bg-black/75 text-white")}>Mature</span>}
        {left && (
          <span className={cn(CHIP, "pointer-events-none absolute right-2 bottom-2 z-20 inline-flex items-center gap-1", ends.soon ? "bg-primary text-primary-foreground" : "bg-black/75 text-white")}>
            <Clock className="size-3.5" aria-hidden />
            <span className="sr-only">{ends.text}</span>
            <span aria-hidden>{left}</span>
          </span>
        )}
      </div>
      <div className="flex flex-1 flex-col p-4">
        <h3 className="heading line-clamp-2 text-[1.4rem] leading-[1.1]">
          {page ? (
            // The whole card opens the game's page; the art's Show button and Claim stay their own.
            <Link href={page} prefetch={false} className="outline-none after:absolute after:inset-0 after:rounded-lg focus-visible:after:ring-2 focus-visible:after:ring-ring">
              {game.title}
            </Link>
          ) : (
            game.title
          )}
        </h3>
        {meta.length > 0 && <p className="mt-1.5 truncate text-sm text-muted-foreground">{meta.join(" · ")}</p>}
        <div className="mt-auto flex items-center justify-between gap-3 pt-4">
          <p className="leading-none">
            <span className={cn("heading", label.free ? "text-[1.75rem] text-primary-text" : "text-[1.35rem]")}>{label.text}</span>
            {label.free && game.worth && <s className="ml-2 text-sm text-muted-foreground">{game.worth}</s>}
          </p>
          {game.claimUrl && (
            <div className="relative z-10 flex flex-col items-end gap-1">
              <LinkButton
                href={game.claimUrl}
                newTab
                rel={storeRel(game.claimSponsored)}
                icon={<StoreIcon emoji={game.store.emoji} />}
                label={`Claim ${game.title} on ${game.store.name} (opens the store${game.claimSponsored ? ", affiliate link" : ""})`}
              >
                {game.keyGiveaway ? "Get key" : "Claim"}
              </LinkButton>
              {game.claimSponsored && <span className="text-xs text-muted-foreground">Affiliate link</span>}
            </div>
          )}
        </div>
      </div>
    </article>
  );
}
