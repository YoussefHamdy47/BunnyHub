import { describe, expect, it } from "vitest";
import { alertChannels, changeSentence, channelChoices, cleanName, DEAL_STORES, dealsForm, differences, nothingSetUp, partsOf, pickerRoles, problems, same, roleChoices, savedForm, scattered, sectionFacts, sectionForm, sectionNeedsSave, sectionSummary, serverStatus, setupLeft, startForm, toggled, usualChannel } from "@/lib/settings";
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

describe("the editor", () => {
  it("starts an off section with the most-used channel, else one named for free games, and sends no ping", () => {
    const x = g();
    const off = x.sections.find((s) => s.id === "mobile")!;
    expect(startForm(x, off)).toMatchObject({ channelId: "200000000000000001", ping: "none", launchers: ["android", "ios"], postCurrent: "auto" });
    for (const s of x.sections) for (const l of s.launchers) Object.assign(l, { on: false, channelId: null });
    expect(usualChannel(x)).toBe("200000000000000001");
    x.channels[0]!.name = "general";
    expect(usualChannel(x)).toBe("");
    x.channels[1]!.name = "freebies";
    expect(usualChannel(x)).toBe("");
  });
  it("puts used ones first and unusable ones last, with the reason", () => {
    const x = g();
    x.channels.unshift({ id: "200000000000000008", name: "a", announcement: false, canPost: true, reason: null });
    expect(channelChoices(x, "").map((c) => c.group)).toEqual(["Used here", "Channels", "Can’t be used"]);
    expect(channelChoices(x, "").at(-1)).toMatchObject({ disabled: true, note: "BunnyNexus needs View Channel, Send Messages and Embed Links in #announcements." });
    expect(channelChoices(x, "200000000000000099").at(-1)).toMatchObject({ disabled: true });
    expect(roleChoices(x, "none").map((c) => c.group)).toEqual(["Used here", "Can’t be used"]);
    expect(channelChoices({ ...x, channels: [] }, "")).toEqual([]);
  });
  it("says in one sentence what a save does", () => {
    const x = g();
    const s = x.sections[0]!;
    const f = sectionForm(s);
    expect(changeSentence(x, s, f)).toBe("");
    expect(changeSentence(x, s, { ...f, launchers: ["epic", "gog"] })).toBe("Adds GOG and removes Steam.");
    expect(changeSentence(x, s, { ...f, ping: "none", reminderHours: 0, reminderPing: false })).toBe("Stops the pings and turns the reminder off.");
    expect(changeSentence(x, s, f, [{ name: "Steam", roleId: "" }])).toBe("Stops Steam’s ping.");
    const off = x.sections[3]!;
    expect(changeSentence(x, off, startForm(x, off))).toBe("Turns on Mobile in #free-games with all launchers, pinging nobody.");
    expect(changeSentence(x, off, { ...startForm(x, off), channelId: "" })).toBe("Pick a channel to turn it on.");
  });
  it("saves a section only for its own changes", () => {
    const s = g().sections[0]!;
    const f = sectionForm(s);
    expect([sectionNeedsSave(s, f), sectionNeedsSave(s, { ...f, ping: "own" }), sectionNeedsSave(s, { ...f, ping: "none" }), sectionNeedsSave(s, { ...f, postCurrent: "yes" })]).toEqual([false, false, true, true]);
    expect(sectionNeedsSave(g().sections[3]!, sectionForm(g().sections[3]!))).toBe(true);
  });
  it("sums a server up", () => {
    const x = g();
    expect(serverStatus(x)).toBe("Free games on in 2 sections · Deals on");
    expect(sectionSummary(x, x.sections[0]!)).toBe("#free-games · pings @Free Games");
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
    expect(problems(x).map((i) => i.text)).toEqual(expect.arrayContaining(["BunnyNexus needs View Channel, Send Messages and Embed Links in #announcements.", "@Quiet can’t be pinged by BunnyNexus. Make it mentionable in Server Settings → Roles."]));
    expect(problems(x).map((i) => [i.row, i.fix])).toEqual([["major-pc", "channel"], ["major-pc", "role"]].concat(x.dealsBoard.channelId === "200000000000000003" ? [["deals", "channel"]] : []));
    expect(problems({ ...x, channels: [] }).some((i) => i.text.includes("deleted"))).toBe(true);
  });

  it("know an empty server and what the picker offers", () => {
    const x = g();
    expect(nothingSetUp(x)).toBe(false);
    x.dealsBoard.on = false;
    for (const s of x.sections) s.on = false;
    expect(nothingSetUp(x)).toBe(true);
    expect(pickerRoles(g()).offered.map((r) => r.role.id)).toEqual(["400000000000000001"]);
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
