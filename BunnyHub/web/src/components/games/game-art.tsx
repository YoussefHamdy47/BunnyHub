import { Img } from "@/components/ui/img";
import { isMediaUrl } from "@/lib/media";
import { cn } from "@/lib/utils";
import { Spoiler } from "./spoiler";

type Props = { title: string; image: string | null; horror: boolean; sizes: string; className?: string; priority?: boolean };

/**
 * A game's art, filling its box. Only art from the contract's media hosts is loaded (through next/image); anything
 * else, or none, shows a plain tile with the title. Horror art is blurred until the visitor asks to see it.
 */
export function GameArt({ title, image, horror, sizes, className, priority }: Props) {
  const art = isMediaUrl(image) ? (
    <Img
      src={image}
      alt={title}
      fill
      sizes={sizes}
      loading={priority ? "eager" : "lazy"}
      fetchPriority={priority ? "high" : "auto"}
      className="absolute inset-0 h-full w-full object-cover"
    />
  ) : (
    <div className="art-fallback absolute inset-0 flex items-end p-4" role="img" aria-label={title}>
      <span className="font-display line-clamp-2 text-xl leading-tight text-foreground/70">{title}</span>
    </div>
  );
  return (
    <div className={cn("relative overflow-hidden bg-surface-2", className)}>
      {horror ? <Spoiler label={title}>{art}</Spoiler> : art}
    </div>
  );
}
