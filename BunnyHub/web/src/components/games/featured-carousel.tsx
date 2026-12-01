"use client";

import { ExternalLink } from "lucide-react";
import { useEffect, useState, useSyncExternalStore } from "react";
import { Button } from "@/components/ui/button";
import { Img } from "@/components/ui/img";
import { isMediaUrl } from "@/lib/media";
import { cn } from "@/lib/utils";
import { GameArt } from "./game-art";
import { StoreMark } from "./store-mark";

/** A featured game, with its time text worked out on the server (so server and browser render the same). */
export type Featured = {
  id: string;
  title: string;
  image: string | null;
  horror: boolean;
  store: { name: string; emoji: string | null };
  worth: string | null;
  ends: string;
  genres: string[];
  claimUrl: string | null;
};

export const ROTATE_MS = 8_000;

function subscribeReducedMotion(onChange: () => void) {
  const q = window.matchMedia("(prefers-reduced-motion: reduce)");
  q.addEventListener("change", onChange);
  return () => q.removeEventListener("change", onChange);
}

/**
 * The home page's front: today's free games as a launcher-style banner, a list to pick from, and the active game's
 * art blurred behind the top of the page. It moves on every 8 s with a progress bar, pauses while hovered or
 * focused, and never moves for visitors who prefer reduced motion.
 */
export function FeaturedCarousel({ items }: { items: Featured[] }) {
  const [active, setActive] = useState(0);
  const [paused, setPaused] = useState(false);
  const reduced = useSyncExternalStore(subscribeReducedMotion, () => window.matchMedia("(prefers-reduced-motion: reduce)").matches, () => true);
  const rotating = !reduced && !paused && items.length > 1;

  useEffect(() => {
    if (!rotating) return;
    const t = setTimeout(() => setActive((i) => (i + 1) % items.length), ROTATE_MS);
    return () => clearTimeout(t);
  }, [active, rotating, items.length]);

  const current = items[active] ?? items[0];
  if (!current) return null;

  return (
    <>
      {/* The page's colour comes from the game itself: its art, blurred, behind the top of the page. */}
      <div className="pointer-events-none absolute inset-x-0 top-0 -z-10 h-[44rem] overflow-hidden" aria-hidden>
        {items.map((g, i) =>
          isMediaUrl(g.image) && !g.horror ? (
            <div key={g.id} className={cn("ambient absolute inset-0 transition-opacity duration-1000", i === active ? "" : "opacity-0!")}>
              <Img src={g.image} alt="" fill sizes="256px" className="h-full w-full scale-125 object-cover blur-3xl saturate-150" />
            </div>
          ) : null,
        )}
      </div>

      <div
        className="grid gap-3 lg:grid-cols-[minmax(0,1fr)_19rem]"
        role="region"
        aria-roledescription="carousel"
        aria-label="Free right now"
        onMouseEnter={() => setPaused(true)}
        onMouseLeave={() => setPaused(false)}
        onFocus={() => setPaused(true)}
        onBlur={() => setPaused(false)}
      >
        <div>
        <div className="edge relative aspect-[16/9] overflow-hidden rounded-lg border bg-surface-2 text-white shadow-2xl shadow-black/30">
          {items.map((g, i) => (
            <div
              key={g.id}
              className={cn("absolute inset-0 transition-opacity duration-700", i === active ? "opacity-100" : "pointer-events-none opacity-0")}
              aria-hidden={i !== active}
              inert={i !== active}
              aria-roledescription="slide"
              aria-label={`${i + 1} of ${items.length}: ${g.title}`}
            >
              <GameArt title={g.title} image={g.image} horror={g.horror} priority={i === 0} sizes="(min-width: 1280px) 900px, (min-width: 1024px) 70vw, 100vw" className="absolute inset-0" />
              <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/90 via-black/30 to-transparent max-sm:hidden" />
              <div className="pointer-events-none absolute inset-0 bg-gradient-to-r from-black/50 to-transparent to-60% max-sm:hidden" />
              <div className="absolute inset-x-0 bottom-0 p-8 max-sm:hidden">
                <SlideInfo game={g} onArt />
              </div>
            </div>
          ))}
        </div>
        {/* On phones the facts sit under the art, so the title never covers it. */}
        <div className="pt-4 sm:hidden" aria-live="polite">
          <SlideInfo game={current} />
        </div>
        </div>

        {items.length > 1 && (
          <ul className="scroll-row -mx-4 flex gap-2 overflow-x-auto px-4 lg:mx-0 lg:h-full lg:flex-col lg:gap-1 lg:overflow-visible lg:px-0" aria-label="Choose a game">
            {items.map((g, i) => {
              const on = i === active;
              return (
                <li key={g.id} className="w-40 shrink-0 lg:flex lg:w-auto lg:flex-1">
                  <button
                    type="button"
                    onClick={() => setActive(i)}
                    aria-current={on ? "true" : undefined}
                    className={cn(
                      "group/item relative flex w-full flex-col gap-2 overflow-hidden rounded-md p-1.5 text-left transition-colors lg:flex-row lg:items-center lg:gap-3 lg:px-2",
                      on ? "bg-surface-2" : "hover:bg-surface-2/60",
                    )}
                  >
                    <span className={cn("relative block aspect-[16/9] w-full shrink-0 overflow-hidden rounded-sm bg-surface-2 lg:w-28", !on && "opacity-70 group-hover/item:opacity-100")}>
                      {isMediaUrl(g.image) && !g.horror && <Img src={g.image} alt="" fill sizes="160px" className="absolute inset-0 h-full w-full object-cover" />}
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className={cn("font-cond line-clamp-2 text-[0.95rem] leading-tight font-bold", !on && "text-muted-foreground group-hover/item:text-foreground")}>{g.title}</span>
                      <span className="mt-0.5 block truncate text-xs text-muted-foreground">{g.store.name}</span>
                    </span>
                    {on && rotating && (
                      <span
                        key={`${active}`}
                        className="absolute inset-x-0 bottom-0 h-0.5 origin-left animate-[progress_8s_linear_forwards] bg-primary"
                        aria-hidden
                      />
                    )}
                    {on && !rotating && <span className="absolute inset-y-1.5 left-0 w-0.5 bg-primary max-lg:hidden" aria-hidden />}
                  </button>
                </li>
              );
            })}
          </ul>
        )}
      </div>
    </>
  );
}

function SlideInfo({ game: g, onArt = false }: { game: Featured; onArt?: boolean }) {
  return (
    <>
      <p className={cn("label flex items-center gap-2", onArt ? "text-white/85" : "text-muted-foreground")}>
        <span className="rounded-sm bg-primary px-1.5 py-0.5 text-primary-foreground">Free now</span>
        <StoreMark name={g.store.name} emoji={g.store.emoji} size={14} />
      </p>
      <h2 className="font-cond mt-3 max-w-2xl text-[2rem] leading-[0.92] font-extrabold uppercase text-balance sm:text-5xl lg:text-6xl">{g.title}</h2>
      <div className="mt-4 flex flex-wrap items-center gap-x-5 gap-y-3">
        {g.claimUrl && (
          <Button asChild size="lg" className="max-sm:w-full">
            <a href={g.claimUrl} rel="noopener noreferrer nofollow" target="_blank" aria-label={`Claim ${g.title} on ${g.store.name} (opens the store)`}>
              Claim free <ExternalLink />
            </a>
          </Button>
        )}
        <p className={cn("text-sm", onArt ? "text-white/85" : "text-muted-foreground")}>
          {g.worth && <s className={cn("mr-2", onArt ? "text-white/60" : "")}>{g.worth}</s>}
          {g.ends}
          {g.genres.length > 0 && <span className={onArt ? "text-white/60" : ""}> · {g.genres.join(", ")}</span>}
        </p>
      </div>
    </>
  );
}
