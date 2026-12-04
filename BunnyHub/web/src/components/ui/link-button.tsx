"use client";

import { useEffect, useState, type ComponentProps, type MouseEvent, type ReactNode } from "react";
import { Button, Spinner } from "./button";

type Props = {
  href: string;
  icon?: ReactNode;
  children: ReactNode;
  /** Opens in a new tab: no loading state, this page stays. */
  newTab?: boolean;
  label?: string;
  /** Instead of the default (a store link's comes from storeRel). */
  rel?: string;
} & Pick<ComponentProps<typeof Button>, "variant" | "size" | "className">;

/** A link drawn as a key. Leaving for another page keeps it pressed with a spinner until the page is gone. */
export function LinkButton({ href, icon, children, newTab = false, label, rel, ...look }: Props) {
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    // Coming back with the browser's Back button restores the page as it was: let the key up again.
    const up = () => setBusy(false);
    window.addEventListener("pageshow", up);
    window.addEventListener("bn:stay", up);
    return () => {
      window.removeEventListener("pageshow", up);
      window.removeEventListener("bn:stay", up);
    };
  }, []);
  useEffect(() => {
    if (!busy) return;
    const t = setTimeout(() => setBusy(false), 8_000);
    return () => clearTimeout(t);
  }, [busy]);
  function go(e: MouseEvent) {
    if (!newTab && e.button === 0 && !e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey) setBusy(true);
  }
  return (
    <Button asChild {...look}>
      <a href={href} onClick={go} aria-busy={busy} aria-label={label} rel={rel ?? (newTab ? "noopener noreferrer nofollow" : "noopener")} target={newTab ? "_blank" : undefined}>
        {busy ? <Spinner /> : icon}
        {children}
      </a>
    </Button>
  );
}
