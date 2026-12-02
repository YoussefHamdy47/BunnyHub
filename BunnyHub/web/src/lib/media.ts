import mediaHosts from "../contract/media-hosts.json";

/**
 * Where game art and video may come from: exactly the hosts in contract/media-hosts.json (the bot keeps media only
 * from these). next.config's images.remotePatterns and the CSP are both built from this list, so they never disagree.
 */
export const MEDIA_HOSTS: readonly string[] = Object.freeze([...mediaHosts.hosts].sort());

/** Video hosts (game trailers), for the CSP's media-src. */
export const VIDEO_HOSTS: readonly string[] = Object.freeze(MEDIA_HOSTS.filter((h) => h.startsWith("video.")));

/**
 * Store icons in the API are Discord custom emojis (the same .png links the bot's cards use). Only this path on
 * Discord's CDN is allowed; it is not game art, so it is kept apart from the media list.
 */
export const DISCORD_EMOJI = { host: "cdn.discordapp.com", pathname: "/emojis/" } as const;

/** True when the URL is https on a media host, so next/image may load it. */
export function isMediaUrl(url: string | null | undefined): url is string {
  if (!url) return false;
  try {
    const u = new URL(url);
    return u.protocol === "https:" && u.port === "" && u.username === "" && MEDIA_HOSTS.includes(u.hostname);
  } catch {
    return false;
  }
}

/** Discord's own pictures on the dashboard host: the visitor's avatar and their servers' icons. */
export const DISCORD_IMAGES = ["/avatars/", "/icons/"] as const;

export function isDiscordImage(url: string | null | undefined): url is string {
  if (!url) return false;
  try {
    const u = new URL(url);
    return u.protocol === "https:" && u.port === "" && u.hostname === DISCORD_EMOJI.host && DISCORD_IMAGES.some((p) => u.pathname.startsWith(p));
  } catch {
    return false;
  }
}

/** True when the URL is a Discord emoji image (a store icon). */
export function isEmojiUrl(url: string | null | undefined): url is string {
  if (!url) return false;
  try {
    const u = new URL(url);
    return u.protocol === "https:" && u.port === "" && u.hostname === DISCORD_EMOJI.host && u.pathname.startsWith(DISCORD_EMOJI.pathname);
  } catch {
    return false;
  }
}
