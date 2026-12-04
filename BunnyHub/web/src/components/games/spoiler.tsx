"use client";

import { Eye } from "lucide-react";
import { useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";

/**
 * Horror and mature art starts blurred with a "Show" button, like Discord spoilers (section 8.6). Showing one picture
 * shows only that one, and only until the page is left: every list and page starts blurred again.
 */
export function Spoiler({ children, label, reason = "Horror game" }: { children: ReactNode; label: string; reason?: string }) {
  const [shown, setShown] = useState(false);
  return (
    <div className="relative h-full w-full">
      <div className={cn("h-full w-full transition-[filter] duration-300", !shown && "scale-110 blur-xl brightness-75")} aria-hidden={!shown}>
        {children}
      </div>
      {!shown && (
        <button
          type="button"
          onClick={() => setShown(true)}
          className="absolute inset-0 z-10 flex flex-col items-center justify-center gap-1 text-sm font-semibold text-white"
          aria-label={`Show the art for ${label} (${reason.toLowerCase()})`}
        >
          <span className="inline-flex items-center gap-1.5 rounded-md bg-black/60 px-3 py-1.5">
            <Eye className="size-4" aria-hidden /> Show
          </span>
          <span className="text-xs text-white/80">{reason}</span>
        </button>
      )}
    </div>
  );
}
