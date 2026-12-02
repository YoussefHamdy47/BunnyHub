import { Clock } from "lucide-react";
import { LinkButton } from "@/components/ui/link-button";
import { centsToDollars, endsIn, timeLeft } from "@/lib/format";
import { cn } from "@/lib/utils";
import type { Deal } from "@/server/bot-api/schemas";
import { GameArt, type Art } from "./game-art";
import { CARD, CARD_SIZES, CHIP } from "./game-card";
import { StoreIcon } from "./store-icon";
import { StoreMark } from "./store-mark";

export type DealWithArt = { deal: Deal; art: Art; emoji: string | null };

/** One deal: art, store, price against the normal price, the discount and the players' rating. */
export function DealCard({ item: { deal, art, emoji }, now, priority }: { item: DealWithArt; now: number; priority?: boolean }) {
  const left = timeLeft(deal.endsAt, now);
  const ends = endsIn(deal.endsAt, false, now);
  return (
    <article className={CARD}>
      <div className="relative">
        <GameArt title={deal.title} art={art} priority={priority} className="aspect-[16/9]" sizes={CARD_SIZES} />
        <StoreMark name={deal.store.name} emoji={emoji} size={14} className={cn(CHIP, "pointer-events-none absolute top-2 left-2 max-w-[75%] bg-black/75 text-white")} />
        {left && (
          <span className={cn(CHIP, "pointer-events-none absolute right-2 bottom-2 inline-flex items-center gap-1", ends.soon ? "bg-primary text-primary-foreground" : "bg-black/75 text-white")}>
            <Clock className="size-3.5" aria-hidden />
            <span className="sr-only">{ends.text}</span>
            <span aria-hidden>{left}</span>
          </span>
        )}
      </div>
      <div className="flex flex-1 flex-col p-4">
        <h3 className="heading line-clamp-2 text-[1.4rem] leading-[1.1]">{deal.title}</h3>
        <p className="mt-1.5 truncate text-sm text-muted-foreground">{[deal.rating, ...deal.genres.slice(0, 2)].filter(Boolean).join(" · ")}</p>
        <div className="mt-auto flex items-end justify-between gap-3 pt-4">
          <div className="leading-none">
            <p className="flex items-center gap-1.5 text-sm">
              <s className="text-muted-foreground">{centsToDollars(deal.normalCents)}</s>
              <span className="font-cond font-bold text-primary-text">−{deal.percentOff}%</span>
            </p>
            <p className="heading mt-1 text-[1.75rem]">{centsToDollars(deal.priceCents)}</p>
          </div>
          <LinkButton href={deal.url} newTab icon={<StoreIcon emoji={emoji} />} label={`${deal.title} on ${deal.store.name} (opens the store)`}>
            Buy
          </LinkButton>
        </div>
      </div>
    </article>
  );
}
