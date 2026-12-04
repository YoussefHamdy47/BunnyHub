import type { Metadata } from "next";
import type { FreePage } from "@/server/bot-api/schemas";
import { accessLabel, isMature, pagePath, utcDate, utcDay } from "./free-game";

/** The neutral picture for previews of mature and adult games, and of games without art. */
export const PREVIEW_IMAGE = "/brand/preview.png";

/**
 * A game page's link preview (Open Graph, Twitter summary_large_image, canonical): exact UTC dates, since a preview is
 * read days later, and never a relative time. Mature and adult games show the neutral picture, never their art; adult
 * games are not indexed. Ended pages stay indexable.
 */
export function previewMeta(page: FreePage, base: URL): Metadata {
  const g = page.game;
  const canonical = new URL(pagePath(g, page.slug)!, base).href;
  const art = isMature(g) ? null : (g.image ?? g.art[0] ?? null);
  const image = art ? { url: art, alt: g.title } : { url: new URL(PREVIEW_IMAGE, base).href, width: 1200, height: 630, alt: "BunnyNexus" };
  const description = previewText(page);
  const title = `${g.title} on ${g.store.name}`;
  return {
    title,
    description,
    alternates: { canonical },
    robots: g.mature?.level === "adult" ? { index: false, follow: false } : undefined,
    openGraph: { type: "website", siteName: "BunnyNexus", title, description, url: canonical, images: [image] },
    twitter: { card: "summary_large_image", title, description, images: [image.url] },
  };
}

/** "Free on Epic Games Store until 5 December 2026, 16:00 UTC. Worth $19.99."; "Ended on 2 December 2026."; "Ended." */
export function previewText({ game: g, status, endedAt }: FreePage): string {
  if (status === "ended") return endedAt ? `Ended on ${utcDay(endedAt)}.` : "Ended.";
  const label = accessLabel(g);
  const until = g.endsAt && !g.endEstimated ? ` until ${utcDate(g.endsAt)}` : "";
  const what = `${label.text} on ${g.store.name}${until}.`;
  return label.free && g.worth ? `${what} Worth ${g.worth}.` : what;
}

/**
 * schema.org VideoGame, only with what is known for sure: the name, its page and, for a live game that is plainly
 * free, an offer at 0 that ends when the store says. No art for mature games; nothing at all for adult-only games and
 * in-game items. Safe inside a script element whatever a title holds.
 */
export function structuredData(page: FreePage, url: string): string | null {
  const g = page.game;
  if (g.mature?.level === "adult" || page.kind === "bonus") return null;
  const free = page.status === "live" && g.access.kind === "free" && g.claimUrl;
  const art = isMature(g) ? null : (g.image ?? g.art[0] ?? null);
  const offer = free ? { "@type": "Offer", price: "0", priceCurrency: "USD", availability: "https://schema.org/InStock", url: g.claimUrl, ...(g.endsAt && !g.endEstimated ? { validThrough: g.endsAt } : {}) } : null;
  const json = { "@context": "https://schema.org", "@type": "VideoGame", name: g.title, url, ...(art ? { image: art } : {}), ...(offer ? { offers: offer } : {}) };
  return JSON.stringify(json).replace(/</g, "\\u003c");
}
