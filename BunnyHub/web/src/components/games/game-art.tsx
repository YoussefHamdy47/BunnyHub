import { Img } from "@/components/ui/img";
import { isMediaUrl } from "@/lib/media";
import { cn } from "@/lib/utils";
import { Spoiler } from "./spoiler";

/** A picture chosen on the server: `sharp` when it fills its box without blurring on a 2x screen. */
export type Art = { url: string; sharp: boolean } | null;

type Props = { title: string; art: Art; horror?: boolean; /** Why it is blurred, when not horror ("Mature game"). */ blur?: string | null; sizes: string; className?: string; priority?: boolean; large?: boolean; /** The whole picture at its own shape. */ whole?: boolean };

/**
 * A game's art, filling its box. Only art from the contract's media hosts is loaded (through next/image). A picture
 * too small to fill the box sharply is shown smaller, on a blurred copy of itself, instead of being stretched. None:
 * a plain tile with the title. Horror art is blurred until the visitor asks to see it.
 */
export function GameArt({ title, art, horror = false, blur = null, sizes, className, priority, large, whole }: Props) {
  const reason = blur ?? (horror ? "Horror game" : null);
  const url = art && isMediaUrl(art.url) ? art.url : null;
  const load = { loading: priority ? ("eager" as const) : ("lazy" as const), fetchPriority: priority ? ("high" as const) : ("auto" as const) };
  if (whole && url) {
    const img = <Img src={url} alt={title} width={640} height={360} sizes={sizes} {...load} className="block h-auto w-full" />;
    return (
      <div className="art relative min-h-24 overflow-hidden rounded-lg bg-surface-2">
        {reason ? (
          <Spoiler label={title} reason={reason}>
            {img}
          </Spoiler>
        ) : (
          img
        )}
        <Plain title={title} className="art-failed" />
      </div>
    );
  }
  const picture = !url ? (
    <Plain title={title} />
  ) : art!.sharp ? (
    <Img src={url} alt={title} fill sizes={sizes} quality={large ? 85 : 75} {...load} className="absolute inset-0 h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.03]" />
  ) : (
    <>
      <Img src={url} alt="" data-backdrop="" fill sizes="64px" loading="lazy" className="absolute inset-0 h-full w-full scale-125 object-cover blur-xl brightness-75" />
      <div className="absolute inset-x-[12%] inset-y-[11%]">
        <Img src={url} alt={title} fill sizes={sizes} {...load} className="h-full w-full object-contain drop-shadow-lg" />
      </div>
    </>
  );
  return (
    <div className={cn("relative overflow-hidden bg-surface-2", url && "art", className)}>
      {reason && url ? (
        <Spoiler label={title} reason={reason}>
          {picture}
        </Spoiler>
      ) : (
        picture
      )}
      {url && <Plain title={title} className="art-failed" />}
    </div>
  );
}

/** Instead of a picture: there is none, or it couldn't be loaded. */
function Plain({ title, className }: { title: string; className?: string }) {
  return (
    <div className={cn("absolute inset-0 flex items-end bg-surface-2 p-4", className)} role="img" aria-label={title}>
      <span className="font-cond line-clamp-2 text-2xl leading-none font-bold text-muted-foreground">{title}</span>
    </div>
  );
}
