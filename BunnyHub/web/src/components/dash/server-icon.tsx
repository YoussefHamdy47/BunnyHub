"use client";

import { useEffect, useRef } from "react";
import { Img } from "@/components/ui/img";
import { sizedIcon, tintOf } from "@/lib/servers";
import { cn } from "@/lib/utils";

/**
 * A server's icon, which also gives its card its colour: the loaded picture (from our own image route, so it may be
 * read) is averaged and set as --h and --s on the nearest [data-tint]. Set through the DOM, so the CSP needs nothing.
 */
export function ServerIcon({ name, icon, className }: { name: string; icon: string | null; className?: string }) {
  const box = useRef<HTMLSpanElement>(null);
  useEffect(() => {
    const img = box.current?.querySelector("img");
    const card = box.current?.closest<HTMLElement>("[data-tint]");
    if (!img || !card) return;
    const apply = () => {
      try {
        const canvas = document.createElement("canvas");
        canvas.width = canvas.height = 24;
        const ctx = canvas.getContext("2d", { willReadFrequently: true });
        if (!ctx || !img.naturalWidth) return;
        ctx.drawImage(img, 0, 0, 24, 24);
        const tint = tintOf(ctx.getImageData(0, 0, 24, 24).data);
        if (!tint) return;
        card.style.setProperty("--h", String(tint.h));
        card.style.setProperty("--s", `${tint.s}%`);
        card.dataset.tint = "icon";
      } catch {
        // Unreadable: the card keeps the plain colour.
      }
    };
    if (img.complete) apply();
    img.addEventListener("load", apply);
    return () => img.removeEventListener("load", apply);
  }, []);
  return (
    <span ref={box} className={cn("server-icon relative grid shrink-0 place-items-center", className)} aria-hidden>
      <span className="server-glow absolute -inset-5 rounded-full" />
      <span className="server-face relative grid size-full place-items-center overflow-hidden rounded-[28%] bg-surface-2 font-cond text-4xl font-bold">
        {icon && <Img src={sizedIcon(icon, 256)} alt="" width={96} height={96} className="size-full object-cover" />}
        <span className={icon ? "icon-failed" : undefined}>{(Array.from(name.trim())[0] ?? "?").toUpperCase()}</span>
      </span>
    </span>
  );
}
