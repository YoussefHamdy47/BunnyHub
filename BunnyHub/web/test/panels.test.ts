import { describe, expect, it } from "vitest";
import { partText, runChain, type Step } from "@/lib/chain";
import { pickDeals } from "@/lib/sample";
import { findServers, SEARCH_FROM } from "@/lib/servers";
import { dealsForm, dealsSentence, fromBot, logosOf, oldPanel, pickerRoles, startDeals, worthSaying, wouldPost } from "@/lib/settings";
import { DealList, Guild } from "@/server/bot-api/schemas";
import { fixture } from "./helpers";

const g = (): Guild => Guild.parse(fixture("guild.json"));
const steps: Step[] = ["section:mobile", "ping:android", "ping:ios"].map((key) => ({ key, what: key, change: { kind: "deals.off" } }));

describe("saves that follow each other", () => {
  it("are sent one at a time, each once, in order", async () => {
    const seen: string[] = [];
    let at = 0;
    const r = await runChain(steps, async (s) => {
      expect(++at).toBe(1);
      seen.push(s.key);
      await new Promise((done) => setTimeout(done, 1));
      at--;
      return true;
    });
    expect(r.ok).toBe(true);
    expect(seen).toEqual(steps.map((s) => s.key));
    expect(r.left).toEqual([]);
  });
  it("stop at the first that isn't confirmed, and never count as saved", async () => {
    for (const fails of [0, 1, 2]) {
      const seen: string[] = [];
      const r = await runChain(steps, async (s) => (seen.push(s.key), s !== steps[fails]));
      expect(r.ok).toBe(false);
      expect(seen).toHaveLength(fails + 1);
      expect(r.done).toEqual(steps.slice(0, fails));
      expect(r.left).toEqual(steps.slice(fails));
    }
  });
  it("say which parts are in and which aren't", () => {
    expect(partText({ done: [steps[0]!], left: steps.slice(1) })).toBe("Saved: section:mobile. Not confirmed: ping:android, ping:ios.");
    expect(partText({ done: [], left: steps })).toBe("Not sent: ping:android, ping:ios.");
    expect(partText({ done: [], left: [steps[0]!] })).toBeNull();
  });
});

describe("the bot's words on the website", () => {
  it("name BunnyNexus instead of I", () => {
    expect(fromBot("I need View Channel, Send Messages and Embed Links in #announcements.")).toBe("BunnyNexus needs View Channel, Send Messages and Embed Links in #announcements.");
    expect(fromBot("@Quiet can't be pinged by me. Make it mentionable.")).toBe("@Quiet can’t be pinged by BunnyNexus. Make it mentionable.");
    expect(fromBot("I can't post in #x.")).toBe("BunnyNexus can’t post in #x.");
    expect(fromBot("Done.\n⚠️ Please also give me Read Message History there, so retries can never double-post.")).toBe("Done.\nPlease also give BunnyNexus Read Message History there, so retries can never double-post.");
    expect(fromBot("⚠️ I'm missing Manage Roles to finish.")).toBe("BunnyNexus is missing Manage Roles to finish.");
    expect(fromBot("⚠️ Not saved:\n• Console: I need View Channel in #x.")).toBe("Not saved:\n• Console: BunnyNexus needs View Channel in #x.");
  });
  it("leave names alone", () => {
    for (const s of ["Major PC now posts Steam in #what-I-need, pinging @All I need.", "@by me is fine"]) expect(fromBot(s)).toBe(s);
  });
  it("are kept after a save only when they add something", () => {
    for (const s of ["Major PC now posts Epic Games Store, Steam in #free-games, pinging @Free Games. Reminder 24 hours before a game ends, with a ping.", "Mobile is now off. Anything already being sent may still arrive.", "Steam now pings @Steam.", "Steam now posts without a ping.", "Role picker posted in #free-games.", "Deals Board on in #deals. It appears there in a moment.", "Deals Board turned off."]) expect(worthSaying(s)).toBe("");
    expect(worthSaying("Mobile now posts Android in #x without a ping.\n⚠️ Please also give me Read Message History there, so retries can never double-post.")).toBe("Please also give BunnyNexus Read Message History there, so retries can never double-post.");
    expect(worthSaying("✅ Deals Board on in #deals, pinging @Deals at most once a day. Use Post Role Picker so members can opt in.")).toBe("Post the role picker so members can opt in.");
    expect(worthSaying("Steam isn't on any more, so there was nothing to change.")).not.toBe("");
    expect(worthSaying("Something new the site doesn't know.")).toBe("Something new the site doesn't know.");
  });
});

describe("rows", () => {
  it("say what an off section would post", () => {
    const x = g();
    expect(wouldPost(x.sections[0]!)).toBe("Epic, Steam, GOG and more");
    expect(wouldPost(x.sections[3]!)).toBe("Android and iOS");
  });
  it("show each logo once", () => {
    expect(logosOf(["playstation", "xbox", "switch", "psplus", "gamepass", "console-items", "other"])).toEqual(["playstation", "xbox", "switch", "console-items"]);
  });
  it("open from the old pages' addresses", () => {
    expect(["free-games", "deals", "roles", "setup", "state", "constructor"].map(oldPanel)).toEqual(["", "#deals", "#roles", "#setup", null, null]);
  });
});

describe("the Deals panel", () => {
  it("starts on a channel named for deals, only one the bot can use", () => {
    const x = g();
    x.dealsBoard = { on: false, channelId: null, style: null, roleId: null, pingStores: [], pingEveryHours: 0 };
    x.channels.push({ id: "200000000000000008", name: "ideals", announcement: false, canPost: true, reason: null }, { id: "200000000000000009", name: "game-deals", announcement: false, canPost: false, reason: "x" });
    expect(startDeals(x).channelId).toBe("");
    x.channels.at(-1)!.canPost = true;
    expect(startDeals(x)).toMatchObject({ channelId: "200000000000000009", style: "posts", roleId: "" });
    expect(dealsSentence(x, startDeals(x))).toBe("Turns on deals in #game-deals with a post for each deal, pinging nobody.");
  });
  it("says what Save does, and nothing about pings while nobody is pinged", () => {
    const x = g();
    const f = dealsForm(x.dealsBoard);
    expect(dealsSentence(x, f)).toBe("");
    expect(dealsSentence(x, { ...f, style: "board", pingStores: ["gog"], pingEveryHours: 6 })).toBe("Changes to one board.");
    expect(dealsSentence(x, { ...f, roleId: "400000000000000001", pingStores: ["gog"], pingEveryHours: 6 })).toBe("Pings @Free Games, pings for GOG only and pings at most every 6 hours.");
  });
  it("previews the first deals of each launcher, and counts them all", () => {
    const list = DealList.parse(fixture("public-deals.json"));
    const many = { ...list, deals: Array.from({ length: 9 }, (_, i) => ({ ...list.deals[0]!, id: `steam:${i}` })).concat(list.deals.slice(2).filter((d) => d.store.id === "gog")) };
    const s = pickDeals(many);
    expect(s.deals).toHaveLength(5);
    expect([s.totals.steam, s.totals.gog, s.all]).toEqual([9, 1, 10]);
  });
});

describe("the role picker as members see it", () => {
  it("labels a role as the bot does", () => {
    const x = g();
    expect(pickerRoles(x).offered.map((o) => [o.role.id, o.name])).toEqual([["400000000000000001", "Epic Games Store, Steam"]]);
    const all = (id: string, role: string) => x.sections.find((s) => s.id === id)!.launchers.forEach((l) => Object.assign(l, { on: l.id !== "console-items", channelId: "200000000000000001", roleId: l.id === "console-items" ? null : role }));
    all("console", "400000000000000001");
    all("major-pc", "400000000000000001");
    expect(pickerRoles(x).offered[0]!.name).toBe("Major PC launchers + Console");
    all("other-pc", "400000000000000001");
    all("mobile", "400000000000000001");
    expect(pickerRoles(x).offered[0]).toMatchObject({ name: "All free games", more: "Every launcher and platform" });
  });
  it("adds the deals role once, and says why a role is left out", () => {
    const x = g();
    Object.assign(x.dealsBoard, { on: true, roleId: "400000000000000002" });
    expect(pickerRoles(x).deals).toBe(false);
    expect(pickerRoles(x).left).toEqual([{ role: x.roles[1], why: "@Quiet can’t be pinged by BunnyNexus. Make it mentionable in Server Settings → Roles." }]);
    Object.assign(x.roles[1]!, { pickable: true });
    expect(pickerRoles(x).offered.map((o) => o.name)).toEqual(["Epic Games Store, Steam", "Game deals"]);
    x.dealsBoard.roleId = "400000000000000001";
    expect(pickerRoles(x).offered.map((o) => o.name)).toEqual(["Epic Games Store, Steam"]);
  });
});

describe("My Servers", () => {
  it("finds by part of a name, without accents or case", () => {
    const list = ["Café Gamers", "Bunny Den", "ｂunny wide"].map((name) => ({ name }));
    expect(findServers(list, "  CAFE ").map((s) => s.name)).toEqual(["Café Gamers"]);
    expect(findServers(list, "bunny")).toHaveLength(2);
    expect(findServers(list, "")).toHaveLength(3);
    expect(findServers(list, "(")).toEqual([]);
    expect(SEARCH_FROM).toBe(9);
  });
});
