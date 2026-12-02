import { LinkButton } from "@/components/ui/link-button";
import { cn } from "@/lib/utils";
import { GameArt, type Art } from "./game-art";
import { CARD, CARD_SIZES, CHIP } from "./game-card";
import { StoreIcon } from "./store-icon";

/** A game that comes with a subscription. Never "free": it says what it is included with. */
export type Included = { id: string; title: string; art: Art; service: "PS Plus" | "Game Pass"; emoji: string | null; meta: string | null; description: string | null; url: string | null };

export function IncludedCard({ item }: { item: Included }) {
  return (
    <article className={CARD}>
      <GameArt title={item.title} art={item.art} className="aspect-[16/9]" sizes={CARD_SIZES} />
      <div className="flex flex-1 flex-col p-4">
        <h3 className="heading line-clamp-2 text-[1.4rem] leading-[1.1]">{item.title}</h3>
        {item.meta && <p className="mt-1.5 truncate text-sm text-muted-foreground">{item.meta}</p>}
        {item.description && <p className="mt-2 line-clamp-3 text-sm leading-relaxed text-muted-foreground">{item.description}</p>}
        <div className="mt-auto flex items-center justify-between gap-3 pt-4">
          <span className={cn(CHIP, "bg-surface-2 whitespace-normal")}>Included with {item.service}</span>
          {item.url && (
            <LinkButton href={item.url} newTab variant="secondary" icon={<StoreIcon emoji={item.emoji} />} label={`${item.title} on the ${item.service === "PS Plus" ? "PlayStation Store" : "Xbox store"} (opens the store)`}>
              View
            </LinkButton>
          )}
        </div>
      </div>
    </article>
  );
}
