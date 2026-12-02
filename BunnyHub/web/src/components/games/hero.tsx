"use client";

import { Clock, ThumbsUp } from "lucide-react";
import { useEffect, useState, useSyncExternalStore } from "react";
import { Img } from "@/components/ui/img";
import { LinkButton } from "@/components/ui/link-button";
import { cn } from "@/lib/utils";
import { StoreIcon } from "./store-icon";
import { StoreMark } from "./store-mark";

/** A featured game, with every text worked out on the server (so server and browser render the same). */
export type Featured = {
  id: string;
  title: string;
  art: string;
  store: { name: string; emoji: string | null };
  worth: string | null;
  ends: string;
  description: string;
  rating: string | null;
  claimUrl: string;
};

export const ROTATE_MS = 8_000;

const QUERY = "(prefers-reduced-motion: reduce)";
function subscribe(onChange: () => void) {
  const q = window.matchMedia(QUERY);
  q.addEventListener("change", onChange);
  return () => q.removeEventListener("change", onChange);
}

/**
 * The top of the home page: the most popular games on the major launchers. The art is never covered by text; the
 * facts sit beside it (under it on phones). It moves on every 8 s, pauses while hovered or focused, and never moves
 * for visitors who prefer reduced motion. The active game's art, blurred, runs up behind the header.
 */
export function Hero({ items }: { items: Featured[] }) {
  const [active, setActive] = useState(0);
  const [hover, setHover] = useState(false);
  const [focus, setFocus] = useState(false);
  const reduced = useSyncExternalStore(subscribe, () => window.matchMedia(QUERY).matches, () => true);
  const rotating = !reduced && !hover && !focus && items.length > 1;
  useEffect(() => {
    if (!rotating) return;
    const t = setTimeout(() => setActive((i) => (i + 1) % items.length), ROTATE_MS);
    return () => clearTimeout(t);
  }, [active, rotating, items.length]);
  const g = items[active] ?? items[0];
  if (!g) return null;

  return (
    <section className="relative isolate" aria-roledescription="carousel" aria-label="Popular free games">
      <div className="pointer-events-none absolute inset-x-0 top-0 -z-10 h-[46rem] overflow-hidden" aria-hidden>
        {items.map((x, i) => (
          <div key={x.id} className={cn("ambient absolute inset-0 transition-opacity duration-1000", i !== active && "opacity-0!")}>
            <Img src={x.art} alt="" fill sizes="256px" loading="eager" fetchPriority="low" className="h-full w-full scale-125 object-cover blur-3xl saturate-150" />
          </div>
        ))}
      </div>
      <div
        className="mx-auto grid max-w-7xl gap-6 px-4 pt-22 sm:px-6 lg:grid-cols-[minmax(0,59rem)_minmax(18rem,1fr)] lg:gap-8 lg:pt-24"
        onPointerEnter={() => setHover(true)}
        onPointerLeave={() => setHover(false)}
        onFocus={() => setFocus(true)}
        onBlur={() => setFocus(false)}
      >
        <div className="relative aspect-[16/9] overflow-hidden rounded-xl bg-surface-2 shadow-2xl shadow-black/40">
          {items.map((x, i) => (
            <Img
              key={x.id}
              src={x.art}
              alt={i === active ? x.title : ""}
              fill
              quality={85}
              sizes="(min-width: 1280px) 944px, (min-width: 1024px) 66vw, 100vw"
              loading="eager"
              fetchPriority={i === 0 ? "high" : "auto"}
              className={cn("absolute inset-0 h-full w-full object-cover transition-opacity duration-700", i === active ? "opacity-100" : "opacity-0")}
            />
          ))}
        </div>

        <div className="flex min-w-0 flex-col">
          {/* Keyed so the facts fade with the art. */}
          <div key={g.id} className="animate-in duration-500 fade-in-0">
            <h2 className="heading text-4xl text-balance sm:text-5xl">{g.title}</h2>
            <p className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1 text-[0.95rem] text-muted-foreground">
              <StoreMark name={g.store.name} emoji={g.store.emoji} size={18} className="font-medium text-foreground" />
              <span className="inline-flex items-center gap-1.5">
                <Clock className="size-4" aria-hidden /> {g.ends}
              </span>
              {g.rating && (
                <span className="inline-flex items-center gap-1.5">
                  <ThumbsUp className="size-4" aria-hidden /> {g.rating}
                </span>
              )}
            </p>
            {g.description && <p className="mt-4 line-clamp-5 max-w-prose leading-relaxed text-muted-foreground">{g.description}</p>}
            <div className="mt-6 flex flex-wrap items-center gap-5">
              <LinkButton href={g.claimUrl} newTab size="lg" icon={<StoreIcon emoji={g.store.emoji} size={22} />} label={`Claim ${g.title} on ${g.store.name} (opens the store)`}>
                Claim
              </LinkButton>
              <p className="leading-none">
                <span className="heading text-4xl text-primary-text">Free</span>
                {g.worth && <s className="ml-2 text-muted-foreground">{g.worth}</s>}
              </p>
            </div>
          </div>
          {items.length > 1 && (
            <ul className="scroll-row -mx-1 mt-8 flex gap-3 overflow-x-auto p-1 lg:mt-auto" aria-label="Choose a game">
              {items.map((x, i) => (
                <li key={x.id} className="shrink-0">
                  <button
                    type="button"
                    onClick={() => setActive(i)}
                    aria-current={i === active ? "true" : undefined}
                    aria-label={`Show ${x.title}`}
                    className={cn("relative block aspect-[16/9] w-28 overflow-hidden rounded-md bg-surface-2 transition-opacity duration-200", i === active ? "opacity-100" : "opacity-55 hover:opacity-100")}
                  >
                    <Img src={x.art} alt="" fill sizes="112px" loading="eager" fetchPriority="low" className="absolute inset-0 h-full w-full object-cover" />
                    {i === active && <span className={cn("absolute inset-x-0 bottom-0 h-1 origin-left bg-primary", rotating && "animate-[progress_8s_linear]")} key={rotating ? "run" : "hold"} aria-hidden />}
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </section>
  );
}
