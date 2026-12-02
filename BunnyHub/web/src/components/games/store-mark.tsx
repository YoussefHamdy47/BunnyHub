import { isEmojiUrl } from "@/lib/media";
import { cn } from "@/lib/utils";
import { LauncherIcon } from "./launcher-icon";

const SIZE: Record<number, string> = { 14: "size-3.5", 16: "size-4", 18: "size-4.5", 20: "size-5", 22: "size-5.5" };

/** A store's icon (the bot's store emoji) and name. Stores without an icon show only the name. */
export function StoreMark({ name, emoji, className, size = 18 }: { name: string; emoji: string | null; className?: string; size?: number }) {
  return (
    <span className={cn("inline-flex min-w-0 items-center gap-1.5", className)}>
      {isEmojiUrl(emoji) && <LauncherIcon emoji={emoji} size={size} className={SIZE[size] ?? "size-5"} />}
      <span className="truncate">{name}</span>
    </span>
  );
}
