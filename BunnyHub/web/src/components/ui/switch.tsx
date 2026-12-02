"use client";

import { cn } from "@/lib/utils";
import { Spinner } from "./button";

/** On or off as the bot last confirmed it: pressing it asks for a change, and it moves only when that is saved. */
export function Switch({ on = false, label, busy, disabled, onPress }: { on?: boolean; label: string; busy?: boolean; disabled?: boolean; onPress: () => void }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={on}
      aria-label={label}
      aria-busy={busy || undefined}
      disabled={disabled}
      onClick={onPress}
      className={cn("switch relative inline-flex h-8 w-14 shrink-0 items-center rounded-full border", !busy && "disabled:opacity-60")}
    >
      <span className="switch-thumb grid size-6 place-items-center rounded-full">{busy && <Spinner className="size-4" />}</span>
    </button>
  );
}
