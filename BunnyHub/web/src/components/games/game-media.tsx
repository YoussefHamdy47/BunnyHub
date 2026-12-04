"use client";

import { Play } from "lucide-react";
import { useState } from "react";
import { Img } from "@/components/ui/img";
import { cn } from "@/lib/utils";
import type { GameDetails } from "@/server/bot-api/schemas";
import { Spoiler } from "./spoiler";

type Item = { kind: "trailer" } | { kind: "shot"; thumb: string; full: string };

/**
 * The trailer and screenshots, as on a store page: one large viewer and a strip to choose from. The trailer never
 * plays by itself and loads nothing until played. Steam's full trailer (HLS) plays where the browser can (Safari);
 * elsewhere the shorter clip plays. Mature art stays behind one "Show" for the whole gallery.
 */
export function GameMedia({ title, trailer, screenshots, blur }: { title: string; trailer: GameDetails["trailer"]; screenshots: GameDetails["screenshots"]; blur: string | null }) {
  const playable = trailer && (trailer.hls || trailer.webm || trailer.mp4) ? trailer : null;
  const items: Item[] = [...(playable ? [{ kind: "trailer" } as const] : []), ...screenshots.map((s) => ({ kind: "shot", thumb: s.thumb, full: s.full }) as const)];
  const [at, setAt] = useState(0);
  if (items.length === 0) return null;
  const current = items[Math.min(at, items.length - 1)]!;

  const gallery = (
    <div>
      <div className="relative aspect-video overflow-hidden rounded-lg border bg-black">
        {current.kind === "trailer" && playable ? (
          <video key="trailer" controls playsInline preload="none" poster={playable.poster ?? undefined} className="size-full" aria-label={`${title} trailer`}>
            {playable.hls && <source src={playable.hls} type="application/vnd.apple.mpegurl" />}
            {playable.webm && <source src={playable.webm} type="video/webm" />}
            {playable.mp4 && <source src={playable.mp4} type="video/mp4" />}
          </video>
        ) : current.kind === "shot" ? (
          <Img key={current.full} src={current.full} alt={`${title} screenshot ${at + 1 - (playable ? 1 : 0)} of ${screenshots.length}`} width={1280} height={720} sizes="(min-width: 1024px) 720px, 100vw" className="size-full object-cover" />
        ) : null}
      </div>
      {items.length > 1 && (
        <ul className="thin-scroll mt-2 flex gap-2 overflow-x-auto pb-2" aria-label={`${title} trailer and screenshots`}>
          {items.map((item, i) => (
            <li key={item.kind === "trailer" ? "trailer" : item.full} className="shrink-0">
              <button
                type="button"
                onClick={() => setAt(i)}
                aria-pressed={i === at}
                aria-label={item.kind === "trailer" ? "Trailer" : `Screenshot ${i + 1 - (playable ? 1 : 0)}`}
                className={cn(
                  "relative block aspect-video w-24 overflow-hidden rounded-md border-2 transition-opacity sm:w-28",
                  i === at ? "border-primary opacity-100" : "border-transparent opacity-70 hover:opacity-100",
                )}
              >
                {item.kind === "trailer" ? (
                  <>
                    {playable?.poster ? (
                      <Img src={playable.poster} alt="" width={224} height={126} sizes="112px" className="size-full object-cover" />
                    ) : (
                      <span className="block size-full bg-surface" />
                    )}
                    <span className="absolute inset-0 flex items-center justify-center bg-black/35">
                      <Play className="size-6 fill-white text-white" aria-hidden />
                    </span>
                  </>
                ) : (
                  <Img src={item.thumb} alt="" width={224} height={126} sizes="112px" className="size-full object-cover" />
                )}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );

  // The blur spreads past its box; the box clips it so it never covers the heading above.
  return blur ? (
    <div className="overflow-hidden rounded-lg">
      <Spoiler label={title} reason={blur}>
        {gallery}
      </Spoiler>
    </div>
  ) : (
    gallery
  );
}
