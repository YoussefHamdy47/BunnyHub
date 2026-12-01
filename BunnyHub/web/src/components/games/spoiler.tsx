"use client";

import { Eye } from "lucide-react";
import { useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";

/** Horror art starts blurred with a "Show" button, like Discord spoilers (section 8.6). */
export function Spoiler({ children, label }: { children: ReactNode; label: string }) {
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
          className="absolute inset-0 flex flex-col items-center justify-center gap-1 text-sm font-semibold text-white"
          aria-label={`Show the art for ${label} (horror)`}
        >
          <span className="inline-flex items-center gap-1.5 rounded-md bg-black/60 px-3 py-1.5">
            <Eye className="size-4" /> Show
          </span>
          <span className="text-xs text-white/80">Horror game</span>
        </button>
      )}
    </div>
  );
}
