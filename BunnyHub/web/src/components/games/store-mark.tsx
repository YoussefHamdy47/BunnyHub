import { Img } from "@/components/ui/img";
import { isEmojiUrl } from "@/lib/media";
import { cn } from "@/lib/utils";

/** A store's icon (the bot's store emoji) and name. Stores without an icon show only the name. */
export function StoreMark({ name, emoji, className, size = 18 }: { name: string; emoji: string | null; className?: string; size?: number }) {
  return (
    <span className={cn("inline-flex min-w-0 items-center gap-1.5", className)}>
      {isEmojiUrl(emoji) && <Img src={emoji} alt="" width={size} height={size} className="shrink-0" />}
      <span className="truncate">{name}</span>
    </span>
  );
}
