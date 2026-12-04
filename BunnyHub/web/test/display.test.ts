import { beforeEach, describe, expect, it, vi } from "vitest";
import type { FreeGame } from "@/server/bot-api/schemas";

vi.mock("server-only", () => ({}));
const sizes = new Map<string, { width: number; height: number }>();
vi.mock("@/server/image-size", async (load) => ({ ...(await load<typeof import("@/server/image-size")>()), imageSize: async (url: string | null) => (url && sizes.get(url)) || null }));

const { postTime, relative, starCount, starQuarters } = await import("@/lib/discord-text");
const { sharpArt } = await import("@/server/public-data");
const { heroes } = await import("@/server/views");
const { sizeOf } = await import("@/server/image-size");

const NOW = Date.parse("2026-12-02T14:00:00Z");
const art = (name: string) => `https://cdn1.epicgames.com/${name}.jpg`;
const game = (id: string, more: Partial<FreeGame> = {}) =>
  ({ id, title: id, image: art(id), art: [], store: { id: "epic", name: "Epic Games Store", emoji: null }, worth: null, endsAt: null, endEstimated: false, description: "", rating: null, claimUrl: "https://store.epicgames.com/p/x", keyGiveaway: false, horror: false, mature: null, access: { kind: "free", service: null, until: null }, ...more }) as unknown as FreeGame;

beforeEach(() => sizes.clear());

describe("Discord's texts", () => {
  it("writes times as Discord does", () => {
    expect(postTime("2026-12-02T09:17:00Z", NOW)).toBe("9:17 AM");
    expect(postTime("2026-12-01T09:17:00Z", NOW)).toBe("Yesterday at 9:17 AM");
    expect(postTime("2026-12-03T16:00:00Z", NOW, true)).toBe("December 3, 2026 at 4:00 PM");
    expect(relative("2026-12-03T04:00:00Z", NOW)).toBe("in 14 hours");
    expect(relative("2026-12-03T16:00:00Z", NOW)).toBe("in a day");
    expect(relative("2026-12-02T13:00:00Z", NOW)).toBe("an hour ago");
  });
  it("draws stars and counts as the bot does", () => {
    expect(starQuarters(78)).toEqual([4, 4, 4, 4, 0]);
    expect(starQuarters(100)).toEqual([4, 4, 4, 4, 4]);
    expect([950, 1_200, 4_299, 12_345, 1_300_000].map(starCount)).toEqual(["950", "1.2K", "4.2K", "12K", "1.3M"]);
  });
});

describe("art", () => {
  it("takes the first picture sharp on a 2x screen, else the largest, else an unmeasured one shown small", async () => {
    sizes.set(art("small"), { width: 460, height: 215 });
    sizes.set(art("wide"), { width: 1920, height: 1080 });
    expect(await sharpArt([art("small"), art("wide")], 300)).toEqual({ url: art("wide"), sharp: true, width: 1920 });
    expect((await sharpArt([art("small")], 300))?.sharp).toBe(false);
    expect(await sharpArt([art("slow")], 300)).toEqual({ url: art("slow"), sharp: false, width: 0 });
    expect((await sharpArt([art("slow"), art("small")], 300))?.url).toBe(art("small"));
    expect(await sharpArt(["https://example.com/x.jpg", null], 300)).toBeNull();
  });
  it("counts only what is left after cropping to the box", async () => {
    sizes.set(art("banner"), { width: 2000, height: 300 });
    expect((await sharpArt([art("banner")], 300))?.sharp).toBe(false);
  });
  it("reads sizes from file headers", () => {
    const png = Buffer.alloc(24);
    png.writeUInt32BE(0x89504e47, 0);
    png.writeUInt32BE(640, 16);
    png.writeUInt32BE(360, 20);
    expect(sizeOf(png)).toEqual({ width: 640, height: 360 });
    expect(sizeOf(Buffer.from("not a picture"))).toBeNull();
  });
});

describe("hero", () => {
  it("features major launchers with sharp art, in the bot's order, without keys, horror, mature games or anything not plainly free", async () => {
    for (const id of ["a", "key", "horror", "mature", "psplus", "itch", "b"]) sizes.set(art(id), { width: 2560, height: 1440 });
    sizes.set(art("blurry"), { width: 1200, height: 675 });
    const list = [game("a"), game("key", { keyGiveaway: true }), game("horror", { horror: true }), game("mature", { mature: { level: "mature" } }), game("psplus", { access: { kind: "subscription", service: { id: "psplus", name: "PS Plus" }, until: null } }), game("blurry"), game("itch", { store: { id: "itch", name: "itch.io", emoji: null } as FreeGame["store"] }), game("unmeasured"), game("b")];
    expect((await heroes(list, NOW)).map((h) => h.id)).toEqual(["a", "b"]);
  });
});
