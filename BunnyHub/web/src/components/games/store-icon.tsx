import { isEmojiUrl } from "@/lib/media";
import { LauncherIcon } from "./launcher-icon";

/** A store's emoji alone, for buttons and chips. */
export function StoreIcon({ emoji, size = 18 }: { emoji: string | null; size?: number }) {
  return isEmojiUrl(emoji) ? <LauncherIcon emoji={emoji} size={size} className={size > 18 ? "size-5" : "size-4.5"} /> : null;
}
