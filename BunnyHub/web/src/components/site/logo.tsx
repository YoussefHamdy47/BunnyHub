"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";

/** The bot's icon: still at rest, animated while its link is hovered or focused, always still with reduced motion. */
export function Logo({ href, className }: { href: string; className?: string }) {
  const [play, setPlay] = useState(false);
  const start = () => setPlay(!window.matchMedia("(prefers-reduced-motion: reduce)").matches);
  const stop = () => setPlay(false);
  return (
    <a href={href} className={cn("inline-flex items-center gap-2.5 rounded-sm", className)} aria-label="BunnyNexus home" onPointerEnter={start} onPointerLeave={stop} onFocus={start} onBlur={stop}>
      <span className="relative size-9 shrink-0 overflow-hidden rounded-full bg-white">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src="/brand/icon-still.webp" alt="" width={36} height={36} className="size-full" />
        {play && (
          // eslint-disable-next-line @next/next/no-img-element
          <img src="/brand/icon-animated.webp" alt="" width={36} height={36} className="absolute inset-0 size-full" data-animated />
        )}
      </span>
      <span className="font-cond text-[1.4rem] font-bold tracking-tight">BunnyNexus</span>
    </a>
  );
}
