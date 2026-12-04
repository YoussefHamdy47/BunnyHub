import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import path from "node:path";
import { accessLabel, blurReason, kindLabel, oneCardPerGame, pageId, pagePath, slugOf, storeRel, utcDate, utcDay } from "@/lib/free-game";
import { previewMeta, previewText, structuredData } from "@/lib/free-game-meta";
import * as S from "@/server/bot-api/schemas";

const fixture = (name: string) => JSON.parse(readFileSync(path.resolve(__dirname, "..", "..", "contract", name), "utf8"));
const access = (kind: string, service: { id: string; name: string } | null = null, until: string | null = null) => ({ access: { kind, service, until } });

describe("access labels", () => {
  it("says Free only for free", () => {
    expect(accessLabel(access("free"))).toEqual({ text: "Free", free: true });
    expect(accessLabel(access("subscription", { id: "psplus", name: "PS Plus" }))).toEqual({ text: "With PS Plus", free: false });
    expect(accessLabel(access("subscription", { id: "gamepass", name: "Game Pass" })).text).toBe("With Game Pass");
    expect(accessLabel(access("subscription")).text).toBe("Needs a subscription");
    expect(accessLabel(access("trial", null, "2026-12-05T16:00:00Z"))).toEqual({ text: "Trial until 5 December 2026, 16:00 UTC", free: false });
    expect(accessLabel(access("unknown"))).toEqual({ text: "Giveaway", free: false });
    // A kind this site doesn't know yet: never free.
    expect(accessLabel(access("rental"))).toEqual({ text: "Giveaway", free: false });
    for (const kind of ["subscription", "trial", "unknown", "rental", "Free"]) expect(accessLabel(access(kind)).text.toLowerCase()).not.toMatch(/\bfree\b/);
  });

  it("names the kind", () => {
    expect(kindLabel("game")).toBe("Full game");
    expect(kindLabel("key")).toBe("Key");
    expect(kindLabel("bonus")).toBe("In-game item");
  });

  it("blurs mature and horror art", () => {
    expect(blurReason({ mature: { level: "adult" }, horror: false })).toBe("Mature game");
    expect(blurReason({ mature: { level: "mature" }, horror: true })).toBe("Mature game");
    expect(blurReason({ mature: null, horror: true })).toBe("Horror game");
    expect(blurReason({ mature: null, horror: false })).toBeNull();
  });
});

describe("page addresses", () => {
  it("make the same slug as the bot", () => {
    expect(slugOf("Celeste")).toBe("celeste");
    expect(slugOf("Pokémon TCG: Pocket — Edition!")).toBe("pokemon-tcg-pocket-edition");
    expect(slugOf("ゲーム")).toBe("game");
    const long = slugOf("A very long name ".repeat(10));
    expect(long.length).toBeLessThanOrEqual(60);
    expect(long.endsWith("-")).toBe(false);
    expect(fixture("public-free-page.json").slug).toBe(slugOf(fixture("public-free-page.json").game.title));
  });

  it("are decided by the ID alone", () => {
    expect(pageId("k7xq2mfa4b-celeste")).toBe("k7xq2mfa4b");
    expect(pageId("k7xq2mfa4b-an-old-name")).toBe("k7xq2mfa4b");
    expect(pageId("k7xq2mfa4b")).toBe("k7xq2mfa4b");
    for (const bad of ["K7XQ2MFA4B-celeste", "k7xq2mfa4-celeste", "k7xq2mfa4b1", "k7xq2mfa4b_celeste", "../k7xq2mfa4b", "k7xq2mfa4b-Celeste", ""]) expect(pageId(bad), bad).toBeNull();
    expect(pagePath({ publicId: "k7xq2mfa4b", title: "Celeste" })).toBe("/free-games/k7xq2mfa4b-celeste");
    expect(pagePath({ publicId: null, title: "Celeste" })).toBeNull();
  });
});

describe("dates and links", () => {
  it("previews use exact UTC dates", () => {
    expect(utcDate("2026-12-05T16:00:00Z")).toBe("5 December 2026, 16:00 UTC");
    expect(utcDay("2026-12-02T09:30:00Z")).toBe("2 December 2026");
  });

  it("store links never send the page address, and affiliate ones are marked", () => {
    expect(storeRel(false)).toBe("noopener noreferrer");
    expect(storeRel(true)).toBe("noopener noreferrer sponsored");
  });

  it("an ended page has no claim link", () => {
    const ended = S.FreePage.parse(fixture("public-free-page-ended.json"));
    expect(ended.status).toBe("ended");
    expect(ended.game.claimUrl).toBeNull();
    expect(ended.endedAt).toBe("2026-12-02T09:30:00Z");
  });
});

describe("link previews (contract v6)", () => {
  const base = new URL("https://bunnynexus.example");
  const live = () => S.FreePage.parse(fixture("public-free-page.json"));

  it("have Open Graph and Twitter tags, a canonical address and exact UTC dates", () => {
    const m = previewMeta(live(), base);
    expect(m.alternates?.canonical).toBe("https://bunnynexus.example/free-games/k7xq2mfa4b-celeste");
    expect(m.openGraph?.url).toBe("https://bunnynexus.example/free-games/k7xq2mfa4b-celeste");
    expect(m.twitter).toMatchObject({ card: "summary_large_image" });
    expect(m.description).toBe("Free on Epic Games Store until 5 December 2026, 16:00 UTC. Worth $19.99.");
    expect(JSON.stringify(m.openGraph?.images)).toContain("cdn1.epicgames.com");
    expect(m.robots).toBeUndefined();
  });

  it("mature and adult games preview the neutral picture; adult pages are not indexed", () => {
    for (const level of ["mature", "adult"] as const) {
      const p = live();
      p.game.mature = { level };
      const m = previewMeta(p, base);
      expect(JSON.stringify(m.openGraph?.images)).toContain("https://bunnynexus.example/brand/preview.png");
      expect(JSON.stringify(m.openGraph?.images)).not.toContain("epicgames");
      expect(m.twitter).toMatchObject({ images: ["https://bunnynexus.example/brand/preview.png"] });
      expect(m.robots).toEqual(level === "adult" ? { index: false, follow: false } : undefined);
      expect(structuredData(p, "https://x.example") === null).toBe(level === "adult");
    }
  });

  it("ended pages say when, stay indexable, and claim no offer", () => {
    const ended = S.FreePage.parse(fixture("public-free-page-ended.json"));
    expect(previewText(ended)).toBe("Ended on 2 December 2026.");
    expect(previewText({ ...ended, endedAt: null })).toBe("Ended.");
    expect(previewMeta(ended, base).robots).toBeUndefined();
    expect(structuredData(ended, "https://x.example")).not.toContain("offers");
  });

  it("never previews an unknown or subscription game as free", () => {
    const p = live();
    p.game.access = { kind: "unknown", service: null, until: null };
    expect(previewText(p)).toBe("Giveaway on Epic Games Store until 5 December 2026, 16:00 UTC.");
    expect(structuredData(p, "https://x.example")).not.toContain("offers");
    p.game.access = { kind: "subscription", service: { id: "psplus", name: "PS Plus" }, until: null };
    expect(previewText(p)).toMatch(/^With PS Plus on /);
  });

  it("structured data can't close its script element", () => {
    const p = live();
    p.game.title = "</script><script>alert(1)</script>";
    expect(structuredData(p, "https://x.example")).not.toContain("<");
  });
});

describe("one card per game", () => {
  it("keeps the first store and names the others", () => {
    const list = S.FreeList.parse(fixture("public-free.json")).games;
    const cards = oneCardPerGame(list);
    const celeste = cards.filter((c) => c.game.title === "Celeste");
    expect(celeste).toHaveLength(1);
    expect(celeste[0]!.game.store.id).toBe("epic");
    expect(celeste[0]!.also).toEqual(["Steam"]);
    expect(cards).toHaveLength(list.length - 1);
  });
});
