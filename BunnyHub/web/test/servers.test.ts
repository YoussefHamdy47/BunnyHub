import { describe, expect, it } from "vitest";
import { sizedIcon, sortServers, tintOf, type Permission } from "@/lib/servers";

const s = (name: string, permission: Permission, id = name) => ({ id, name, permission });
const fill = (r: number, g: number, b: number, a = 255, n = 16) => Array.from({ length: n }, () => [r, g, b, a]).flat();

describe("My Servers", () => {
  it("sorts owner, administrator, Manage Server, then by name", () => {
    const list = [s("zebra", "manage_server"), s("Beta", "administrator"), s("alpha", "administrator"), s("Room 10", "owner"), s("room 2", "owner"), s("Same", "manage_server", "2"), s("same", "manage_server", "1")];
    expect(sortServers(list).map((x) => `${x.name}/${x.id}`)).toEqual(["room 2/room 2", "Room 10/Room 10", "alpha/alpha", "Beta/Beta", "same/1", "Same/2", "zebra/zebra"]);
    expect(list[0]!.name).toBe("zebra");
  });
  it("asks Discord for a sharp icon", () => {
    expect(sizedIcon("https://cdn.discordapp.com/icons/1/a.png?size=64", 256)).toBe("https://cdn.discordapp.com/icons/1/a.png?size=256");
  });
  it("takes a card's tint from its icon", () => {
    expect(tintOf(fill(255, 0, 0))!.h).toBe(0);
    expect(tintOf(fill(0, 0, 255))!.h).toBe(240);
    expect(tintOf([...fill(250, 250, 250), ...fill(0, 160, 0)])!.h).toBe(120);
    expect(tintOf(fill(128, 128, 128))!.s).toBe(0);
    expect(tintOf(fill(255, 0, 0, 0))).toBeNull();
    // Reds on both sides of 0 degrees stay red.
    const { h } = tintOf([...fill(255, 0, 40), ...fill(255, 40, 0)])!;
    expect(Math.min(h, 360 - h)).toBeLessThan(3);
  });
});
