import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { consoleLabel, pacific, plainDay } from "@/lib/console-labels";
import * as S from "@/server/bot-api/schemas";

const a = (kind: string, service: { id: string; name: string } | null = null, until: string | null = null) => ({ kind, service, until });

describe("console labels: every access case", () => {
  it("free", () => {
    expect(consoleLabel(a("free"))).toEqual({ text: "Free", sub: null });
  });

  it("PS Plus by tier: only Essential's monthly games say Free, and always name the tier", () => {
    expect(consoleLabel(a("subscription", { id: "ps-plus-essential", name: "PS Plus Essential" }))).toEqual({ text: "Free with PS Plus Essential", sub: null });
    expect(consoleLabel(a("subscription", { id: "ps-plus-extra", name: "PS Plus Extra" }))).toEqual({ text: "With PS Plus Extra", sub: null });
    expect(consoleLabel(a("subscription", { id: "ps-plus-premium", name: "PS Plus Premium" }))).toEqual({ text: "With PS Plus Premium", sub: null });
  });

  it("Game Pass", () => {
    expect(consoleLabel(a("subscription", { id: "game-pass", name: "Game Pass" }))).toEqual({ text: "With Game Pass", sub: null });
    expect(consoleLabel(a("subscription", { id: "game-pass-ultimate", name: "Game Pass Ultimate" })).text).toBe("With Game Pass Ultimate");
  });

  it("a subscription without a named service never says free", () => {
    expect(consoleLabel(a("subscription"))).toEqual({ text: "Needs a subscription", sub: null });
  });

  it("Free Play Days that need Game Pass: the plan, and the end date on the line under it", () => {
    const fpd = a("trial", { id: "game-pass-essential", name: "Game Pass Essential" }, "2026-12-07T07:59:00Z");
    expect(consoleLabel(fpd)).toEqual({ text: "With Game Pass Essential", sub: "Try until Sun 6 Dec" });
    expect(consoleLabel(fpd).text.toLowerCase()).not.toMatch(/\bfree\b/);
    expect(consoleLabel(a("trial", { id: "game-pass-essential", name: "Game Pass Essential" }))).toEqual({ text: "With Game Pass Essential", sub: null });
  });

  it("Free Play Days anyone can play: Free to try, with the time only when it is known", () => {
    expect(consoleLabel(a("trial", null, "2026-12-08T18:00:00Z"), { exact: true })).toEqual({ text: "Free to try until Tue 8 Dec, 10:00 am PT", sub: null });
    expect(consoleLabel(a("trial", null, "2026-12-07T07:59:00Z"))).toEqual({ text: "Free to try until Sun 6 Dec", sub: null });
    expect(consoleLabel(a("trial"))).toEqual({ text: "Free to try", sub: null });
  });

  it("in-game items, whatever their access", () => {
    for (const kind of ["unknown", "free", "subscription", "trial"]) expect(consoleLabel(a(kind), { item: true })).toEqual({ text: "In-game item", sub: null });
  });

  it("unknown and kinds this site doesn't know are a Giveaway, never free", () => {
    expect(consoleLabel(a("unknown"))).toEqual({ text: "Giveaway", sub: null });
    expect(consoleLabel(a("rental"))).toEqual({ text: "Giveaway", sub: null });
    expect(consoleLabel(a("Free"))).toEqual({ text: "Giveaway", sub: null });
  });

  it("says Free only for free, Essential's monthly games and trials anyone can play", () => {
    const saysFree = [
      a("free"),
      a("subscription", { id: "ps-plus-essential", name: "PS Plus Essential" }),
      a("trial", null, "2026-12-07T07:59:00Z"),
    ];
    const never = [
      a("subscription"),
      a("subscription", { id: "ps-plus-extra", name: "PS Plus Extra" }),
      a("subscription", { id: "ps-plus-premium", name: "PS Plus Premium" }),
      a("subscription", { id: "game-pass", name: "Game Pass" }),
      a("trial", { id: "game-pass-essential", name: "Game Pass Essential" }, "2026-12-07T07:59:00Z"),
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
    expect(pacific("2026-12-09T17:00:00Z", true)).toBe("Wed 9 Dec, 9:00 am PT");
    expect(plainDay("2026-12-31")).toBe("Thu 31 Dec");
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
      { text: "With Game Pass Essential", sub: "Try until Sun 6 Dec" },
      { text: "Free to try until Tue 8 Dec, 10:00 am PT", sub: null },
    ]);
    expect(consoleLabel(c.playstation.items[0]!.access, { item: true }).text).toBe("In-game item");
    expect(c.switch.items).toEqual([]);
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
