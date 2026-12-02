import { Gift, Package } from "lucide-react";
import { Img } from "@/components/ui/img";
import { isEmojiUrl } from "@/lib/media";
import { cn } from "@/lib/utils";

const OTHER = new Set(["other", "console-items"]);

/**
 * A launcher's icon: the bot's own emoji, or a neutral icon when it has none or it can't be loaded. Never a gap.
 * `className` gives the size.
 */
export function LauncherIcon({ id, emoji, size = 20, className = "size-5" }: { id?: string; emoji: string | null; size?: number; className?: string }) {
  const Neutral = id && OTHER.has(id) ? Gift : Package;
  const shown = isEmojiUrl(emoji);
  return (
    <span className={cn("relative inline-block shrink-0 text-muted-foreground", className)} aria-hidden>
      {shown && <Img src={emoji} alt="" width={size} height={size} loading="eager" className="size-full object-contain" />}
      <Neutral className={cn("inset-0 size-full", shown && "icon-failed")} strokeWidth={1.75} />
    </span>
  );
}
