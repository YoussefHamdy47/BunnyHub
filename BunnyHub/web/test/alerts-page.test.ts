import { describe, expect, it } from "vitest";
import free from "../../contract/public-free.json";
import { canceledText, cardWords } from "@/lib/alerts";
import { typePreviews } from "@/lib/sample";
import { SECTION_IDS } from "@/lib/settings";
import { Alerts, FreeList } from "@/server/bot-api/schemas";
import onFixture from "../../contract/me-alerts.json";

const on = { ...Alerts.parse(onFixture), state: "on" as const, sections: ["major-pc"], enabled: true };

describe("what a card says", () => {
  it("is what is saved, or what saving changes", () => {
    expect(cardWords(on, "major-pc", true)).toBe("On");
    expect(cardWords(on, "mobile", false)).toBe("Off");
    expect(cardWords(on, "mobile", true)).toBe("On after you save");
    expect(cardWords(on, "major-pc", false)).toBe("Off after you save");
    expect(cardWords({ ...on, enabled: false }, "major-pc", true)).toBe("Picked");
    expect(cardWords({ ...on, enabled: false }, "mobile", false)).toBeNull();
    expect(cardWords({ ...on, state: "off" }, "mobile", true)).toBeNull();
  });
  it("Cancel says it and what may still arrive", () => {
    expect(canceledText(0)).toBe("Canceled. DMs are off.");
    expect(canceledText(1)).toBe("Canceled. DMs are off. One message already being sent may still arrive.");
  });
});

describe("the preview", () => {
  const game = { ...FreeList.parse(free).games[0]!, section: "major-pc", endsAt: "2026-12-05T16:00:00Z", horror: false, keyGiveaway: false };
  const at = (now: string, games = [game]) => typePreviews(games, Date.parse(now), () => "ref", SECTION_IDS, () => null);
  it("is a game that is free now", () => {
    const s = at("2026-12-04T00:00:00Z")["major-pc"]!;
    expect(s.example).toBeUndefined();
    expect(s.game.claimUrl).toBe(game.claimUrl);
  });
  it("shows a past game as an example without any link to claim", () => {
    const s = at("2026-12-06T00:00:00Z")["major-pc"]!;
    expect(s.example).toBe(true);
    expect(s.game.title).toBe(game.title);
    expect([s.game.claimUrl, s.game.checkoutUrl, s.game.mobile]).toEqual([null, null, []]);
  });
  it("prefers a current game over a past one", () => {
    const past = { ...game, id: "epic:old", title: "Old", endsAt: "2026-12-01T00:00:00Z" };
    expect(at("2026-12-04T00:00:00Z", [past, game])["major-pc"]!.game.title).toBe(game.title);
  });
  it("has a made-up example for every type otherwise", () => {
    const all = at("2026-12-04T00:00:00Z", []);
    for (const id of SECTION_IDS) {
      expect(all[id]!.example).toBe(true);
      expect(all[id]!.game.section).toBe(id);
      expect([all[id]!.game.claimUrl, all[id]!.game.checkoutUrl]).toEqual([null, null]);
    }
  });
});
