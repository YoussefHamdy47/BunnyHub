import type { NextConfig } from "next";
import { DISCORD_EMOJI, DISCORD_IMAGES, MEDIA_HOSTS } from "./src/lib/media";
import { PHASE_PRODUCTION_BUILD } from "next/constants";
import { legalProblem } from "./src/lib/legal";
import { OFFLINE_CSP, STATIC_SECURITY_HEADERS } from "./src/lib/security-headers";

/** A browser must always ask for the newest service worker and offline page. HSTS comes from the proxy. */
const OFFLINE_FILES = [{ key: "Cache-Control", value: "no-cache" }];

const nextConfig: NextConfig = {
  output: "standalone",
  poweredByHeader: false,
  // A save is a small form; anything bigger isn't ours.
  experimental: { serverActions: { bodySizeLimit: "32kb" } },
  reactStrictMode: true,
  // The dev server is opened on both local hosts (public 127.0.0.1, dashboard localhost; section 13).
  allowedDevOrigins: ["127.0.0.1", "localhost"],
  images: {
    // Only the contract's media hosts (section 6.6), no wildcard; plus Discord's emoji path for store icons.
    remotePatterns: [
      ...MEDIA_HOSTS.map((hostname) => ({ protocol: "https" as const, hostname, port: "", pathname: "/**" })),
      { protocol: "https" as const, hostname: DISCORD_EMOJI.host, port: "", pathname: `${DISCORD_EMOJI.pathname}**` },
      ...DISCORD_IMAGES.map((p) => ({ protocol: "https" as const, hostname: DISCORD_EMOJI.host, port: "", pathname: `${p}**` })),
    ],
    // A redirect from an allowed host is not checked against remotePatterns again, so follow none.
    maximumRedirects: 0,
    formats: ["image/avif", "image/webp"],
    minimumCacheTTL: 3600,
    // 85 for the hero's large art, 75 for everything else.
    qualities: [75, 85],
  },
  // Headers that every response gets, static files included. The CSP is per request (src/proxy.ts).
  async headers() {
    return [
      { source: "/:path*", headers: STATIC_SECURITY_HEADERS },
      ...["/sw.js", "/offline.html", "/offline.css", "/offline.js"].map((source) => ({ source, headers: OFFLINE_FILES })),
      { source: "/offline.html", headers: [{ key: "Content-Security-Policy", value: OFFLINE_CSP }] },
    ];
  },
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
};

/** A build for a public address stops while the Privacy Policy or Terms miss a fact. */
export default function config(phase: string): NextConfig {
  const problem = phase === PHASE_PRODUCTION_BUILD ? legalProblem(process.env.PUBLIC_URL) : null;
  if (problem) throw new Error(problem);
  return nextConfig;
}
