"use client";

import { useEffect, useRef, type ReactNode } from "react";
import { gameTheme, pickColour } from "@/lib/game-colour";
import { isMediaUrl } from "@/lib/media";
import { cn } from "@/lib/utils";

/**
 * Gives a game page its art's colour. A 64 px copy of the art comes from this site's own image service (same origin,
 * so a canvas may read it), and the colour found replaces the site's accent inside this element: buttons, the price,
 * links, focus rings. The page is drawn in the site's colours first and changes once the colour is known; art without
 * a clear colour keeps them. Set through the CSS object model, which the strict CSP allows (it has no inline styles).
 */
export function GameTint({ art, className, children }: { art: string | null; className?: string; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el || !isMediaUrl(art)) return;
    let live = true;
    const img = new Image();
    img.decoding = "async";
    img.onload = () => {
      if (!live) return;
      try {
        const canvas = document.createElement("canvas");
        canvas.width = 48;
        canvas.height = Math.max(1, Math.round((48 * img.naturalHeight) / Math.max(1, img.naturalWidth)));
        const ctx = canvas.getContext("2d", { willReadFrequently: true });
        if (!ctx) return;
        ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
        const colour = pickColour(ctx.getImageData(0, 0, canvas.width, canvas.height).data);
        if (!colour) return;
        const theme = gameTheme(colour);
        for (const [name, value] of Object.entries(theme.light)) el.style.setProperty(`--gl-${name.slice(2)}`, value);
        for (const [name, value] of Object.entries(theme.dark)) el.style.setProperty(`--gd-${name.slice(2)}`, value);
        el.dataset.tinted = "";
      } catch {
        // A picture the canvas can't read leaves the site's colours.
      }
    };
    const src = `/_next/image?url=${encodeURIComponent(art)}&w=64&q=75`;
    // The image service may time out the first time it fetches a large original; it is cached by the second try.
    let retry: ReturnType<typeof setTimeout> | undefined;
    img.onerror = () => {
      img.onerror = null;
      // Setting src again, even to the same address, loads it again.
      if (live) retry = setTimeout(() => (img.src = src), 2500);
    };
    img.src = src;
    return () => {
      live = false;
      img.onload = null;
      img.onerror = null;
      clearTimeout(retry);
    };
  }, [art]);
  return (
    <div ref={ref} className={cn("game-tint", className)}>
      {children}
    </div>
  );
}
