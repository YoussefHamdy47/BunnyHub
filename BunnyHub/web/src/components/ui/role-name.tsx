"use client";

import { useEffect, useRef } from "react";
import { cn } from "@/lib/utils";

/**
 * A Discord role's name in its colour, lightened or darkened until it reads on this theme (globals.css .role-name).
 * The colour is set through the DOM, so the CSP needs nothing. 0 is Discord's "no colour".
 */
export function RoleName({ name, color, className }: { name: string; color: number; className?: string }) {
  const el = useRef<HTMLElement>(null);
  useEffect(() => {
    if (color > 0) el.current?.style.setProperty("--role", `#${color.toString(16).padStart(6, "0").slice(-6)}`);
    else el.current?.style.removeProperty("--role");
  }, [color]);
  return (
    <bdi ref={el} data-coloured={color > 0 || undefined} className={cn("role-name", className)}>
      {name}
    </bdi>
  );
}
