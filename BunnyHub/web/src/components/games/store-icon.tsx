import { Img } from "@/components/ui/img";
import { isEmojiUrl } from "@/lib/media";

/** A store's emoji alone, for buttons and chips. */
export function StoreIcon({ emoji, size = 18 }: { emoji: string | null; size?: number }) {
  return isEmojiUrl(emoji) ? <Img src={emoji} alt="" width={size} height={size} className="shrink-0" /> : null;
}
