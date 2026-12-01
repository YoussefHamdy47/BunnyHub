"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { cn } from "@/lib/utils";

const NAV = [{ href: "/free-games", label: "Free games" }];

/** The main nav; the current section is underlined in the accent. */
export function NavLinks() {
  const path = usePathname();
  return (
    <nav aria-label="Main" className="flex h-full items-stretch">
      {NAV.map((n) => {
        const current = path === n.href || path.startsWith(`${n.href}/`);
        return (
          <Link
            key={n.href}
            href={n.href}
            aria-current={current ? "page" : undefined}
            className={cn(
              "label -mb-px flex items-center border-b-2 px-2 transition-colors",
              current ? "border-primary text-foreground" : "border-transparent text-muted-foreground hover:text-foreground",
            )}
          >
            {n.label}
          </Link>
        );
      })}
    </nav>
  );
}
