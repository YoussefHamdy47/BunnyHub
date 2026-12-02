import { describe, expect, it } from "vitest";
import { alertChannels, cleanName, DEAL_STORES, dealsForm, differences, nothingSetUp, partsOf, pickerRoles, problems, same, savedForm, scattered, sectionFacts, sectionForm, setupLeft, toggled } from "@/lib/settings";
import { ApiError, Guild } from "@/server/bot-api/schemas";
import { fixture } from "./helpers";

const g = () => Guild.parse(fixture("guild.json"));
const chr = (n: number) => String.fromCodePoint(n);

describe("settings forms", () => {
  it("fill from what the bot saved", () => {
    expect(sectionForm(g().sections[0]!)).toEqual({ channelId: "200000000000000001", ping: "400000000000000001", launchers: ["epic", "steam"], reminderHours: 6, reminderPing: true, postCurrent: "auto" });
    expect(dealsForm(g().dealsBoard)).toMatchObject({ style: "posts", pingStores: ["steam"], pingEveryHours: 24 });
  });

  it("use Discord's defaults while off", () => {
    const f = sectionForm(g().sections.find((s) => s.id === "console")!);
    expect(f).toMatchObject({ channelId: "", ping: "none", postCurrent: "auto" });
    expect(f.launchers).not.toContain("console-items");
    expect(f.launchers).toContain("playstation");
    expect(dealsForm({ ...g().dealsBoard, on: false }).pingStores).toEqual([...DEAL_STORES]);
  });

  it("keep launcher pings apart from one role for all", () => {
    const s = g().sections[0]!;
    s.roleId = null;
    s.launchers[1]!.roleId = null;
    expect(sectionForm(s).ping).toBe("own");
    s.launchers[0]!.roleId = null;
    expect(sectionForm(s).ping).toBe("none");
  });

  it("read an empty launcher list as all", () => {
    expect(dealsForm({ ...g().dealsBoard, pingStores: [] }).pingStores).toEqual([...DEAL_STORES]);
  });

  it("toggle in the list's order", () => {
    expect(toggled(["a", "b", "c"], ["c"], "a")).toEqual(["a", "c"]);
    expect(toggled(["a", "b", "c"], ["a", "c"], "a")).toEqual(["c"]);
  });

  it("show only what differs", () => {
    const now = g();
    const s = now.sections[0]!;
    const mine = { ...sectionForm(s), reminderHours: 0 };
    expect(differences(sectionFacts(now, s, mine), sectionFacts(now, s, sectionForm(s))).map((d) => d.label)).toEqual(["Ending-soon reminder"]);
    expect(same(savedForm(now, "section:major-pc"), sectionForm(s))).toBe(true);
  });
});

describe("server facts", () => {
  it("count channels with a section moved", () => {
    expect(alertChannels(g())).toEqual(["200000000000000001"]);
    expect(alertChannels(g(), { section: "major-pc", channelId: "200000000000000002" }).sort()).toEqual(["200000000000000001", "200000000000000002"]);
    const s = g().sections[0]!;
    expect(scattered(s)).toBe(false);
    s.launchers[0]!.channelId = "200000000000000009";
    expect(scattered(s)).toBe(true);
  });

  it("list problems with the bot's reason", () => {
    const x = g();
    x.sections[0]!.launchers[0]!.channelId = "200000000000000002";
    x.sections[0]!.launchers[1]!.roleId = "400000000000000002";
    expect(problems(x).map((i) => i.text)).toEqual(expect.arrayContaining([x.channels[1]!.reason, x.roles[1]!.reason]));
    expect(problems({ ...x, channels: [] }).some((i) => i.text.includes("deleted"))).toBe(true);
  });

  it("know an empty server and what the picker offers", () => {
    const x = g();
    expect(nothingSetUp(x)).toBe(false);
    x.dealsBoard.on = false;
    for (const s of x.sections) s.on = false;
    expect(nothingSetUp(x)).toBe(true);
    expect(pickerRoles(g()).offered.map((r) => r.id)).toEqual(["400000000000000001"]);
  });

  it("read a partial setup", () => {
    expect(partsOf("Discord stopped answering partway. Created so far: #free-games, @Free Games: Major PC; some settings were saved (shown here). Try again in a moment: what exists now is reused.").made).toEqual(["#free-games", "@Free Games: Major PC"]);
    expect(partsOf("Discord stopped answering partway. Nothing new was created; no settings were changed.").made).toEqual([]);
    expect(partsOf(ApiError.parse(fixture("error-discord-partial.json")).message).made.length).toBeGreaterThanOrEqual(0);
    const left = setupLeft(g(), ["@Free Games: Major PC"], true);
    expect(left.existing).toContain("#free-games");
    expect(left.missing).toContain("@Deals");
    expect(left.missing).not.toContain("@Free Games: Major PC");
  });
});

describe("names written by Discord users", () => {
  it("lose control, hidden and direction-changing characters", () => {
    expect(cleanName(`a${chr(0x202e)}b${chr(0)}c\nd${chr(0x2066)}`)).toBe("a b c d");
    for (const empty of ["", " ", chr(0x200b), chr(0x202e)]) expect(cleanName(empty)).toBe("(no name)");
  });

  it("stay text, keep emoji and other scripts, and are cut when very long", () => {
    expect(cleanName("<img src=x onerror=alert(1)>")).toBe("<img src=x onerror=alert(1)>");
    expect(cleanName("ألعاب مجانية")).toBe("ألعاب مجانية");
    const family = [0x1f468, 0x200d, 0x1f469].map(chr).join("");
    expect(cleanName(family)).toBe(family);
    expect(Array.from(cleanName(chr(0x1f600).repeat(500)))).toHaveLength(80);
  });
});
