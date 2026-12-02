import { cn } from "@/lib/utils";
import { DISCORD_PATH, TOPGG_PATH } from "./brand-paths";

function Mark({ d, className }: { d: string; className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={cn("size-[1.15em]", className)} aria-hidden>
      <path d={d} />
    </svg>
  );
}

export const DiscordIcon = ({ className }: { className?: string }) => <Mark d={DISCORD_PATH} className={className} />;
export const TopggIcon = ({ className }: { className?: string }) => <Mark d={TOPGG_PATH} className={className} />;
