import { AtSign, BadgePercent, Gamepad2, Monitor, Puzzle, Smartphone, type LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";

/** Each row's own icon; its colour is [data-hue] in globals.css. */
export const HUE_ICON: Record<string, LucideIcon> = { "major-pc": Monitor, "other-pc": Puzzle, console: Gamepad2, mobile: Smartphone, deals: BadgePercent, roles: AtSign };

export function IconTile({ icon: Icon, on, className }: { icon: LucideIcon; on: boolean; className?: string }) {
  return (
    <span data-on={on || undefined} className={cn("icon-tile grid size-11 shrink-0 place-items-center rounded-xl", className)} aria-hidden>
      <Icon className="size-6" />
    </span>
  );
}
