"use client";

import { useEffect, useState } from "react";
import { cn } from "@/lib/utils";

const TABS = [
  { id: "playstation", label: "PlayStation" },
  { id: "xbox", label: "Xbox" },
  { id: "switch", label: "Switch" },
] as const;

/**
 * The Console page's jump tabs: plain links to each platform's section (they work without JavaScript), kept in view
 * under the site header, with the section being read marked as current.
 */
export function ConsoleTabs() {
  const [current, setCurrent] = useState<string | null>(null);
  useEffect(() => {
    const sections = TABS.map((t) => document.getElementById(t.id)).filter((s): s is HTMLElement => s !== null);
    if (sections.length === 0) return;
    const update = () => {
      // The last section whose top has passed the tabs (header + tabs, about 8rem).
      let found: string | null = null;
      for (const s of sections) if (s.getBoundingClientRect().top <= 140) found = s.id;
      // At the very bottom, the last section (too short to reach the tabs) is the one being read.
      const atBottom = window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 2;
      if (atBottom && sections.at(-1)!.getBoundingClientRect().top < window.innerHeight) found = sections.at(-1)!.id;
      setCurrent(found);
    };
    update();
    window.addEventListener("scroll", update, { passive: true });
    window.addEventListener("resize", update);
    return () => {
      window.removeEventListener("scroll", update);
      window.removeEventListener("resize", update);
    };
  }, []);
  return (
    <nav aria-label="Platforms" className="sticky top-16 z-30 -mx-4 mb-8 border-b bg-background/90 px-4 backdrop-blur-md sm:-mx-6 sm:px-6">
      <ul className="flex gap-1">
        {TABS.map((t) => (
          <li key={t.id}>
            <a
              href={`#${t.id}`}
              aria-current={current === t.id ? "location" : undefined}
              className={cn(
                "-mb-px inline-block border-b-2 px-3 py-3 font-cond text-lg font-semibold transition-colors",
                current === t.id ? "border-foreground text-foreground" : "border-transparent text-muted-foreground hover:text-foreground",
              )}
            >
              {t.label}
            </a>
          </li>
        ))}
      </ul>
    </nav>
  );
}
