import { MEDIA_HOSTS, VIDEO_HOSTS, DISCORD_EMOJI } from "./media";

/** Section 9.4: set on every response (static files too, through next.config's headers()). */
export const STATIC_SECURITY_HEADERS: { key: string; value: string }[] = [
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "Cross-Origin-Opener-Policy", value: "same-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=(), usb=()" },
];

/** The offline page (public/offline.html) is a fixed file, so its policy is fixed too. */
export const OFFLINE_CSP = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'";

/** HSTS starts at 5 minutes for the first week (section 9.4); browsers ignore it over plain http. */
export const HSTS = "max-age=300";

export type Area = "public" | "dashboard";

/**
 * Section 9.4's strict CSP with a per-request nonce. Images and video only from the contract's media hosts
 * (and Discord's CDN for store icons on the public host, avatars on the dashboard host). Development adds only
 * what `next dev` needs: 'unsafe-eval' for React's dev tools.
 */
export function contentSecurityPolicy(nonce: string, area: Area, dev: boolean, publicOrigin = ""): string {
  const images = area === "public"
    ? ["'self'", "data:", ...MEDIA_HOSTS.map((h) => `https://${h}`), `https://${DISCORD_EMOJI.host}${DISCORD_EMOJI.pathname}`]
    : ["'self'", "data:", `https://${DISCORD_EMOJI.host}`];
  const directives: [string, string[]][] = [
    ["default-src", ["'none'"]],
    ["script-src", ["'self'", `'nonce-${nonce}'`, "'strict-dynamic'", ...(dev ? ["'unsafe-eval'"] : [])]],
    ["style-src", ["'self'", `'nonce-${nonce}'`]],
    ["img-src", images],
    ["font-src", ["'self'"]],
    ["connect-src", ["'self'"]],
    ["manifest-src", ["'self'"]],
    // public/sw.js, which only keeps the offline page.
    ["worker-src", ["'self'"]],
    // Logging out posts to the dashboard host, which then sends the visitor to the public site.
    ["form-action", area === "public" ? ["'none'"] : ["'self'", ...(publicOrigin ? [publicOrigin] : [])]],
    ["frame-ancestors", ["'none'"]],
    ["base-uri", ["'none'"]],
    ["object-src", ["'none'"]],
  ];
  if (area === "public") directives.splice(4, 0, ["media-src", VIDEO_HOSTS.map((h) => `https://${h}`)]);
  return directives.map(([name, values]) => `${name} ${values.join(" ")}`).join("; ");
}
