import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { consoleLabel, pacific, plainDay } from "@/lib/console-labels";
import { plainTitle } from "@/lib/titles";
import * as S from "@/server/bot-api/schemas";

const a = (kind: string, service: { id: string; name: string } | null = null, until: string | null = null) => ({ kind, service, until });
const GPE = { id: "game-pass-essential", name: "Game Pass Essential" };

describe("console labels: a short label, then a date line", () => {
  it("free", () => {
    expect(consoleLabel(a("free"))).toEqual({ text: "Free", sub: null });
    expect(consoleLabel(a("free", null, "2026-12-07T07:59:00Z"))).toEqual({ text: "Free", sub: "Until Sun 6 Dec" });
  });

  it("PS Plus by tier: only Essential's monthly games say Free, and always name the tier; the claim day goes under it", () => {
    expect(consoleLabel(a("subscription", { id: "ps-plus-essential", name: "PS Plus Essential" }), { line: "Until Mon 4 Jan" })).toEqual({
      text: "Free with PS Plus Essential",
      sub: "Until Mon 4 Jan",
    });
    expect(consoleLabel(a("subscription", { id: "ps-plus-extra", name: "PS Plus Extra" }))).toEqual({ text: "With PS Plus Extra", sub: null });
    expect(consoleLabel(a("subscription", { id: "ps-plus-premium", name: "PS Plus Premium" }))).toEqual({ text: "With PS Plus Premium", sub: null });
  });

  it("Game Pass, with the page's date line", () => {
    expect(consoleLabel(a("subscription", { id: "game-pass", name: "Game Pass" }))).toEqual({ text: "With Game Pass", sub: null });
    expect(consoleLabel(a("subscription", { id: "game-pass", name: "Game Pass" }), { line: "From Tue 8 Dec" })).toEqual({ text: "With Game Pass", sub: "From Tue 8 Dec" });
    expect(consoleLabel(a("subscription", { id: "game-pass-ultimate", name: "Game Pass Ultimate" })).text).toBe("With Game Pass Ultimate");
  });

  it("a subscription without a named service never says free", () => {
    expect(consoleLabel(a("subscription"))).toEqual({ text: "Needs a subscription", sub: null });
  });

  it("Free Play Days that need Game Pass: the plan, then Until with the day only when only a day is known", () => {
    const fpd = a("trial", GPE, "2026-12-07T07:59:00Z");
    expect(consoleLabel(fpd)).toEqual({ text: "With Game Pass Essential", sub: "Until Sun 6 Dec" });
    expect(consoleLabel(a("trial", GPE, "2026-12-08T18:00:00Z"), { exact: true })).toEqual({ text: "With Game Pass Essential", sub: "Until Tue 8 Dec, 10 am PT" });
    expect(consoleLabel(a("trial", GPE))).toEqual({ text: "With Game Pass Essential", sub: null });
  });

  it("Free Play Days anyone can play: Free to try, then Until with the time only when it is known", () => {
    expect(consoleLabel(a("trial", null, "2026-12-08T18:00:00Z"), { exact: true })).toEqual({ text: "Free to try", sub: "Until Tue 8 Dec, 10 am PT" });
    expect(consoleLabel(a("trial", null, "2026-12-07T07:59:00Z"))).toEqual({ text: "Free to try", sub: "Until Sun 6 Dec" });
    expect(consoleLabel(a("trial"))).toEqual({ text: "Free to try", sub: null });
  });

  it("in-game items, whatever their access, with their end day", () => {
    for (const kind of ["unknown", "free", "subscription", "trial"]) expect(consoleLabel(a(kind), { item: true })).toEqual({ text: "In-game item", sub: null });
    expect(consoleLabel(a("unknown", null, "2026-12-20T02:00:00Z"), { item: true })).toEqual({ text: "In-game item", sub: "Until Sat 19 Dec" });
  });

  it("unknown and kinds this site doesn't know are a Giveaway, never free", () => {
    expect(consoleLabel(a("unknown"))).toEqual({ text: "Giveaway", sub: null });
    expect(consoleLabel(a("rental"))).toEqual({ text: "Giveaway", sub: null });
    expect(consoleLabel(a("Free"))).toEqual({ text: "Giveaway", sub: null });
  });

  it("labels are short: none is longer than the longest the owner set", () => {
    const all = [
      a("free"),
      a("subscription", { id: "ps-plus-essential", name: "PS Plus Essential" }),
      a("subscription", { id: "ps-plus-premium", name: "PS Plus Premium" }),
      a("subscription", { id: "game-pass", name: "Game Pass" }),
      a("trial", GPE, "2026-12-07T07:59:00Z"),
      a("trial", null, "2026-12-08T18:00:00Z"),
      a("unknown"),
    ];
    for (const x of all) expect(consoleLabel(x, { exact: true }).text.length).toBeLessThanOrEqual("Free with PS Plus Essential".length);
  });

  it("says Free only for free, Essential's monthly games and trials anyone can play", () => {
    const saysFree = [a("free"), a("subscription", { id: "ps-plus-essential", name: "PS Plus Essential" }), a("trial", null, "2026-12-07T07:59:00Z")];
    const never = [
      a("subscription"),
      a("subscription", { id: "ps-plus-extra", name: "PS Plus Extra" }),
      a("subscription", { id: "ps-plus-premium", name: "PS Plus Premium" }),
      a("subscription", { id: "game-pass", name: "Game Pass" }),
      a("trial", GPE, "2026-12-07T07:59:00Z"),
      a("unknown"),
      a("rental"),
    ];
    for (const x of saysFree) expect(consoleLabel(x).text).toMatch(/\bFree\b/);
    for (const x of never) {
      const l = consoleLabel(x);
      expect(`${l.text} ${l.sub ?? ""}`.toLowerCase()).not.toMatch(/\bfree\b/);
    }
  });

  it("formats Pacific dates", () => {
    expect(pacific("2026-12-07T07:59:00Z", false)).toBe("Sun 6 Dec");
    expect(pacific("2026-12-09T17:00:00Z", true)).toBe("Wed 9 Dec, 9 am PT");
    expect(pacific("2026-12-09T17:30:00Z", true)).toBe("Wed 9 Dec, 9:30 am PT");
    expect(pacific("2026-12-09T20:00:00Z", true)).toBe("Wed 9 Dec, 12 pm PT");
    expect(plainDay("2026-12-31")).toBe("Thu 31 Dec");
  });
});

describe("titles without trademark marks", () => {
  it("drops ™ and ®, never anything else", () => {
    expect(plainTitle("Battlefield™ 6")).toBe("Battlefield 6");
    expect(plainTitle("Train Sim World® 7: Standard Edition")).toBe("Train Sim World 7: Standard Edition");
    expect(plainTitle("A Game About Digging A Hole™")).toBe("A Game About Digging A Hole");
    expect(plainTitle("Grabbed by the Ghoulies (TM)")).toBe("Grabbed by the Ghoulies");
    expect(plainTitle("R.B.I. Baseball (R)evolution")).toBe("R.B.I. Baseball (R)evolution");
    expect(plainTitle("Symphonia 𝄞")).toBe("Symphonia 𝄞");
    expect(plainTitle("™")).toBe("™");
  });
});

describe("contract v8 console fixture", () => {
  const fixture = JSON.parse(readFileSync(path.resolve(__dirname, "..", "..", "contract", "public-console.json"), "utf8"));

  it("parses, and every entry's label follows the table", () => {
    const c = S.Console.parse(fixture);
    const tiers = c.playstation.psPlus.map((t) => consoleLabel(t.games[0]!.access).text);
    expect(tiers).toEqual(["Free with PS Plus Essential", "With PS Plus Extra"]);
    expect(consoleLabel(c.xbox.gamePass.leaving[0]!.access).text).toBe("With Game Pass");
    const fpd = c.xbox.freePlayDays!.games.map((g) => consoleLabel(g.access, { exact: g.endsAtExact }));
    expect(fpd).toEqual([
      { text: "With Game Pass Essential", sub: "Until Sun 6 Dec" },
      { text: "Free to try", sub: "Until Tue 8 Dec, 10 am PT" },
    ]);
    expect(consoleLabel(c.playstation.items[0]!.access, { item: true })).toEqual({ text: "In-game item", sub: "Until Sat 19 Dec" });
    expect(c.switch.items).toEqual([]);
  });

  it("titles are shown without ™, and Free Play Days games carry their art and store page", () => {
    const c = S.Console.parse(fixture);
    expect(c.xbox.gamePass.leaving[0]!.title).toBe("Final Fantasy");
    expect(c.xbox.gamePass.leaving[0]!.cover).toMatch(/^https:\/\/store-images\.s-microsoft\.com\//);
    const [house, diablo] = c.xbox.freePlayDays!.games;
    expect(house!.image).toMatch(/^https:\/\/store-images\.s-microsoft\.com\//);
    expect(house!.url).toBe("https://www.xbox.com/en-US/games/store/x/9N67Z2D5PHW2");
    expect(diablo!.image).toBeNull();
  });

  it("sources say which are behind", () => {
    const c = S.Console.parse(fixture);
    expect(c.sources.filter((s) => s.stale).map((s) => s.label)).toEqual(["Pure Xbox feed"]);
  });

  it("console deals carry no access unless a price needs a membership, and never unknown", () => {
    const c = S.Console.parse(fixture);
    for (const d of [...c.playstation.deals, ...c.xbox.deals]) {
      expect(d.access === undefined || d.access.kind === "subscription").toBe(true);
    }
    expect(c.playstation.deals.length).toBeGreaterThan(0);
    expect(() => S.Console.parse({ ...fixture, playstation: { ...fixture.playstation, deals: [{ ...fixture.playstation.deals[0], extra: 1 }] } })).toThrow();
  });

  it("Leaving shows dated games first, and an unmatched title has no date", () => {
    const c = S.Console.parse(fixture);
    expect(c.xbox.gamePass.leaving.map((g) => g.leavingOn)).toEqual(["2026-12-31", null]);
  });
});

describe("the Console page's status line", async () => {
  const { consoleStatus } = await import("@/server/views");
  const now = Date.parse("2026-12-05T12:00:00Z");
  const at = "2026-12-05T11:55:00Z";
  const ok = (id: string, label: string) => ({ id, label, updatedAt: at, stale: false });

  it("shows only when it was updated while every source is fine, never \"sources ok\"", () => {
    const s = consoleStatus({ updatedAt: at, sources: [ok("ps_plus", "PS Plus (PlayStation Blog)")] }, now)!;
    expect(s).toEqual({ updated: "Updated 5 min ago", behind: [] });
    expect(JSON.stringify(s)).not.toMatch(/sources ok/);
  });

  it("names a source that is behind, in plain words, with when it was last checked", () => {
    const sources = [
      ok("ps_plus", "PS Plus (PlayStation Blog)"),
      { id: "game_pass_leaving", label: "Game Pass leaving list", updatedAt: "2026-12-04T22:00:00Z", stale: true },
      { id: "game_pass_coming", label: "Game Pass coming list", updatedAt: "2026-12-04T20:00:00Z", stale: true },
      { id: "gamerpower_console", label: "GamerPower console items", updatedAt: null, stale: true },
      { id: "something_new", label: "Some new feed", updatedAt: "2026-12-05T00:00:00Z", stale: true },
    ];
    expect(consoleStatus({ updatedAt: at, sources }, now)!.behind).toEqual([
      "Game Pass info last checked 16 h ago",
      "In-game items has not been checked yet",
      "Some new feed last checked 12 h ago",
    ]);
  });

  it("shows nothing before the first read", () => {
    expect(consoleStatus({ updatedAt: null, sources: [] }, now)).toBeNull();
  });
});
