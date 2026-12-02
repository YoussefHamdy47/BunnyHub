import type { Guild } from "@/server/bot-api/schemas";

/**
 * The settings pages' view of one server: forms filled from what the bot saved, the same choices and defaults as the
 * Discord forms, and plain-word facts. Display only: the bot checks every rule again and its answer is what counts.
 */
export type Section = Guild["sections"][number];
export type Launcher = Section["launchers"][number];
export type Channel = Guild["channels"][number];
export type Role = Guild["roles"][number];

export const SECTION_IDS = ["major-pc", "other-pc", "console", "mobile"] as const;
export const REMINDERS = [0, 24, 6] as const;
export const REMINDER_LABEL: Record<number, string> = { 0: "Off", 24: "24 hours before", 6: "6 hours before" };
export const POST_CURRENT = ["auto", "yes", "no"] as const;
export const POST_CURRENT_LABEL: Record<(typeof POST_CURRENT)[number], string> = {
  auto: "Only if the channel is new for this section",
  yes: "Yes, post them now",
  no: "No, only future games",
};
export const STYLES = ["posts", "board"] as const;
export const STYLE_LABEL: Record<(typeof STYLES)[number], string> = { posts: "A post for each deal", board: "One board, kept up to date" };
export const COOLDOWNS = [6, 12, 24] as const;
export const DEAL_STORES = ["steam", "gog", "playstation", "xbox", "nintendo"] as const;
export const DEAL_STORE_NAME: Record<(typeof DEAL_STORES)[number], string> = { steam: "Steam", gog: "GOG", playstation: "PlayStation", xbox: "Xbox", nintendo: "Nintendo" };
/** Free-game channels a server may use. */
export const MAX_CHANNELS = 5;
/** Not ticked when a section is first turned on, as in Discord. */
const OPT_IN = new Set(["console-items"]);

/** Launchers by the short names people use. */
const SHORT: Record<string, string> = {
  epic: "Epic",
  ubisoft: "Ubisoft",
  ea: "EA",
  "drm-free": "DRM-Free",
  switch: "Switch",
  psplus: "PS Plus",
  gamepass: "Game Pass",
  "console-items": "In-game items",
};
export function shortName(l: { id: string; name: string }): string {
  return Object.hasOwn(SHORT, l.id) ? SHORT[l.id]! : cleanName(l.name);
}
export function sectionName(s: { id: string; name: string }): string {
  return s.id === "major-pc" ? "Major PC" : cleanName(s.name);
}

/** The bot's launcher emojis (the settings answer has no icons). */
const PLAYSTATION = "1572185535043215361";
const XBOX = "1572185536851091466";
const NINTENDO = "1572185538616631337";
const EMOJI: Record<string, string> = {
  epic: "824679104220626954",
  steam: "705062577817780315",
  gog: "1572185523924115587",
  ubisoft: "1572185526381977680",
  ea: "1572185527870816359",
  battlenet: "1572185529687089235",
  itchio: "1572185532002336848",
  "drm-free": "1572185533533388821",
  playstation: PLAYSTATION,
  psplus: PLAYSTATION,
  xbox: XBOX,
  gamepass: XBOX,
  switch: NINTENDO,
  nintendo: NINTENDO,
  android: "1572185540030242857",
  ios: "1572185541514891267",
};
export function launcherEmoji(id: string): string | null {
  const e = Object.hasOwn(EMOJI, id) ? EMOJI[id] : undefined;
  return e ? `https://cdn.discordapp.com/emojis/${e}.png` : null;
}

// ---- names written by Discord users ----

/** Names are untrusted: no control or direction-changing characters, one line, 80 characters at most unless it's a sentence. */
export function cleanName(name: string, max = 80): string {
  const one = name
    .replace(/(?!\p{Join_Control})[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/gu, " ")
    .replace(/\s+/g, " ")
    .trim();
  const chars = Array.from(one);
  return !/[^\s\p{C}]/u.test(one) ? "(no name)" : chars.length > max ? `${chars.slice(0, max - 1).join("")}…` : one;
}

export function channelName(g: Guild, id: string | null): string {
  if (!id) return "No channel";
  const c = g.channels.find((x) => x.id === id);
  return c ? `#${cleanName(c.name)}` : "a channel that isn’t listed";
}

export function roleName(g: Guild, id: string | null): string {
  if (!id) return "No ping";
  const r = g.roles.find((x) => x.id === id);
  return r ? `@${cleanName(r.name)}` : "a role that isn’t listed";
}

// ---- the bot's own words, on the website ----

const START = "(^|[.:!]\\s+|\\n\\s*|[•⚠ℹ✅]\\uFE0F?\\s*)";
const SAID: [RegExp, string][] = [
  [new RegExp(`${START}I need\\b`, "gu"), "$1BunnyNexus needs"],
  [new RegExp(`${START}I['’]m missing\\b`, "gu"), "$1BunnyNexus is missing"],
  [new RegExp(`${START}I can['’]t\\b`, "gu"), "$1BunnyNexus can’t"],
  [/can['’]t be pinged by me\b/g, "can’t be pinged by BunnyNexus"],
  [/\bgive me (?=(?:Read|View|Send|Manage|Embed|Mention) )/g, "give BunnyNexus "],
  [/below both my role and yours/g, "below both BunnyNexus’s role and yours"],
  [/because of my permissions \(is my role high enough\?\)/g, "because of BunnyNexus’s permissions (is its role high enough?)"],
  [/(^|\n)(?:[⚠ℹ✅]\uFE0F?)+\s*/gu, "$1"],
];

/** The bot writes "I need…" in Discord; here it is named. Only its own phrases change, not a channel's or role's name. */
export function fromBot(text: string): string {
  return SAID.reduce((t, [from, to]) => t.replace(from, to), text);
}

const ROUTINE = [
  /^.+ now posts .+$/,
  /^.+ is now off\..*$/,
  /^.+ now (pings .+|posts without a ping)\.$/,
  /^Role picker posted in .+\.$/,
  /^Deals Board (turned off|on in .+ It appears there in a moment)\.$/,
  /^(✅ )?Auto-setup done\..*$/,
  /^Pings: .+\.$/,
  /^Members can pick their pings from the role picker in .+$/,
];

/** The bot's answer to a saved change, without what the page shows anyway. Empty when it adds nothing, such as a warning. */
export function worthSaying(message: string): string {
  const lines = message.split("\n").map((l) => l.replace(/^(✅ )?Deals Board on in .+, pinging .+ at most once a day\. ?/, "").replace("Use Post Role Picker so", "Post the role picker so"));
  return fromBot(lines.filter((l) => l.trim() !== "" && !ROUTINE.some((r) => r.test(l))).join("\n")).trim();
}

// ---- forms ----

/** "none", "own" (each launcher keeps its own ping) or a role's id. */
export type Ping = string;
export type SectionForm = { channelId: string; ping: Ping; launchers: string[]; reminderHours: number; reminderPing: boolean; postCurrent: string };
export type DealsForm = { channelId: string; style: string; roleId: string; pingStores: string[]; pingEveryHours: number };
export type Form = SectionForm | DealsForm | string | boolean;

export function sectionForm(s: Section): SectionForm {
  const on = s.launchers.filter((l) => l.on);
  return {
    channelId: s.on ? (s.channelId ?? "") : "",
    ping: !s.on ? "none" : (s.roleId ?? (on.some((l) => l.roleId) ? "own" : "none")),
    launchers: s.on ? on.map((l) => l.id) : s.launchers.filter((l) => !OPT_IN.has(l.id)).map((l) => l.id),
    reminderHours: s.reminderHours,
    reminderPing: s.reminderPing,
    postCurrent: "auto",
  };
}

export function dealsForm(d: Guild["dealsBoard"]): DealsForm {
  return {
    channelId: d.on ? (d.channelId ?? "") : "",
    style: d.on && d.style ? d.style : "posts",
    roleId: d.on ? (d.roleId ?? "") : "",
    // No launcher listed means every launcher pings.
    pingStores: d.on && d.pingStores.length > 0 ? DEAL_STORES.filter((s) => d.pingStores.includes(s)) : [...DEAL_STORES],
    pingEveryHours: d.on && (COOLDOWNS as readonly number[]).includes(d.pingEveryHours) ? d.pingEveryHours : 24,
  };
}

/** What the bot has saved for one card, by the card's key. */
export function savedForm(g: Guild, key: string): Form {
  const [kind, id] = key.split(":");
  if (kind === "section") {
    const s = g.sections.find((x) => x.id === id);
    return s ? sectionForm(s) : "";
  }
  if (kind === "ping") return g.sections.flatMap((s) => s.launchers).find((l) => l.id === id)?.roleId ?? "";
  if (kind === "deals") return dealsForm(g.dealsBoard);
  if (kind === "picker") return g.rolePicker?.channelId ?? "";
  return true;
}

/** Without "post current games now", which is an instruction and never a saved setting. */
export function withoutPost(form: Form): Form {
  return typeof form === "object" && "postCurrent" in form ? { ...form, postCurrent: "auto" } : form;
}

export function same(a: unknown, b: unknown): boolean {
  return JSON.stringify(a) === JSON.stringify(b);
}

/** Adds or removes one value, keeping the order of `all`. */
export function toggled(all: readonly string[], chosen: readonly string[], id: string): string[] {
  return all.filter((x) => (x === id ? !chosen.includes(x) : chosen.includes(x)));
}

// ---- sensible choices, and what goes first in a picker ----

/** How often each channel is used here. */
function channelUse(g: Guild): Map<string, number> {
  const out = new Map<string, number>();
  const add = (id: string | null) => id && out.set(id, (out.get(id) ?? 0) + 1);
  for (const s of g.sections) for (const l of s.launchers) if (l.on) add(l.channelId);
  return out;
}

const NAMED = /free[-_ ]?(games?|stuff)|freebies?|giveaways?/i;

/** Where a section starts: the most-used alert channel, else one named for free games. Only one the bot can post in. */
export function usualChannel(g: Guild): string {
  const use = channelUse(g);
  const open = g.channels.filter((c) => c.canPost);
  const most = open.filter((c) => use.has(c.id)).sort((a, b) => use.get(b.id)! - use.get(a.id)!)[0];
  if (most) return most.id;
  return use.size >= MAX_CHANNELS ? "" : (open.find((c) => NAMED.test(c.name))?.id ?? "");
}

/** A section's form to start from: what is saved, or the usual choices while it's off. */
export function startForm(g: Guild, s: Section): SectionForm {
  const f = sectionForm(s);
  return s.on ? f : { ...f, channelId: usualChannel(g) };
}

/** The Deals Board's form to start from: what is saved, or a channel named for deals while it's off. */
export function startDeals(g: Guild): DealsForm {
  const f = dealsForm(g.dealsBoard);
  return g.dealsBoard.on ? f : { ...f, channelId: g.channels.find((c) => c.canPost && /(^|[^a-z])deals?([^a-z]|$)/i.test(c.name))?.id ?? "" };
}

/** Where an old settings page's address leads on Home; null when there was no such page. */
export function oldPanel(page: string): string | null {
  const to: Record<string, string> = { "free-games": "", deals: "#deals", roles: "#roles", setup: "#setup" };
  return Object.hasOwn(to, page) ? to[page]! : null;
}

export type Choice = { value: string; label: string; color?: number; note?: string; disabled?: boolean; group: string };
const CANT = "Can’t be used";
const why = (text: string | null) => (text ? cleanName(fromBot(text), 400) : "BunnyNexus can’t use it.");
/** Used ones first, unusable ones last. The bot's own order within each. */
const ordered = (list: Choice[]) => {
  const rank = (c: Choice) => (c.group === CANT ? 2 : c.group.startsWith("Used") ? 0 : 1);
  return [...list].sort((a, b) => rank(a) - rank(b));
};

export function channelChoices(g: Guild, value: string): Choice[] {
  const use = channelUse(g);
  if (g.dealsBoard.channelId) use.set(g.dealsBoard.channelId, 1);
  if (g.rolePicker) use.set(g.rolePicker.channelId, 1);
  const out: Choice[] = g.channels.map((c) => ({
    value: c.id,
    label: `#${cleanName(c.name)}`,
    disabled: !c.canPost,
    note: !c.canPost ? why(c.reason) : c.announcement ? "Announcement channel" : undefined,
    group: !c.canPost ? CANT : use.has(c.id) ? "Used here" : "Channels",
  }));
  if (value && !out.some((o) => o.value === value)) out.push({ value, label: channelName(g, value), group: CANT, disabled: true, note: "It was deleted, or you can’t see it." });
  return ordered(out);
}

export function roleChoices(g: Guild, value: string): Choice[] {
  const used = new Set(g.sections.flatMap((s) => s.launchers.flatMap((l) => (l.on && l.roleId ? [l.roleId] : []))));
  if (g.dealsBoard.roleId) used.add(g.dealsBoard.roleId);
  const out: Choice[] = g.roles.map((r) => ({
    value: r.id,
    label: `@${cleanName(r.name)}`,
    color: r.color,
    disabled: !r.canPing,
    note: r.canPing ? undefined : why(r.reason),
    group: !r.canPing ? CANT : used.has(r.id) ? "Used here" : "Roles",
  }));
  if (value && value !== "none" && value !== "own" && !out.some((o) => o.value === value)) out.push({ value, label: roleName(g, value), group: CANT, disabled: true, note: "It was deleted." });
  return ordered(out);
}

// ---- one sentence of what a save would do ----

const CAP = 40;
const named = (g: Guild, id: string) => {
  const c = g.channels.find((x) => x.id === id);
  return c ? `#${cleanName(c.name, CAP)}` : "a channel that isn’t listed";
};
const pinged = (g: Guild, id: string) => {
  const r = g.roles.find((x) => x.id === id);
  return r ? `@${cleanName(r.name, CAP)}` : "a role that isn’t listed";
};
const some = (names: string[]) => (names.length <= 3 ? names.join(", ") : `${names.length} launchers`);

/** "#free-games · pings @Free Games" */
export function sectionSummary(g: Guild, s: Section): string {
  const on = s.launchers.filter((l) => l.on);
  const channels = [...new Set(on.flatMap((l) => (l.channelId ? [l.channelId] : [])))];
  const roles = [...new Set(on.flatMap((l) => (l.roleId ? [l.roleId] : [])))];
  const where = channels.length === 1 ? named(g, channels[0]!) : `${channels.length} channels`;
  const ping = roles.length === 0 ? "no ping" : roles.length === 1 ? `pings ${pinged(g, roles[0]!)}` : `pings ${roles.length} roles`;
  return `${where} · ${ping}`;
}

/** "Epic, Steam": the launchers that are on. */
export function launchersOn(s: Section): string {
  const on = s.launchers.filter((l) => l.on);
  return on.length === s.launchers.length && on.length > 3 ? "All launchers" : some(on.map(shortName));
}

/** "Epic, Steam, GOG and more": what a section that is off would post. */
export function wouldPost(s: Section): string {
  const all = s.launchers.filter((l) => !OPT_IN.has(l.id)).map(shortName);
  if (all.length > 3) return `${all.slice(0, 3).join(", ")} and more`;
  return all.length < 2 ? (all[0] ?? "") : `${all.slice(0, -1).join(", ")} and ${all.at(-1)}`;
}

/** Each logo once: some launchers share one. */
export function logosOf(ids: readonly string[]): string[] {
  const seen = new Set<string>();
  return ids.filter((id) => {
    const key = launcherEmoji(id) ?? (id === "console-items" ? "other" : id);
    return !seen.has(key) && seen.add(key);
  });
}

export function dealsSummary(g: Guild): string {
  const d = g.dealsBoard;
  return `${d.channelId ? named(g, d.channelId) : "no channel"} · ${d.roleId ? `pings ${pinged(g, d.roleId)}` : "no ping"}`;
}

/** "Free games on in 2 sections · Deals on" */
export function serverStatus(g: Guild): string {
  const n = g.sections.filter((s) => s.on).length;
  return `Free games ${n === 0 ? "off" : `on in ${n} ${n === 1 ? "section" : "sections"}`} · Deals ${g.dealsBoard.on ? "on" : "off"}`;
}

function sentenceOf(parts: string[]): string {
  if (parts.length === 0) return "";
  const text = parts.length > 1 ? `${parts.slice(0, -1).join(", ")} and ${parts.at(-1)}` : parts[0]!;
  return `${text[0]!.toUpperCase()}${text.slice(1)}.`;
}

/** What Save will do, in one sentence. `pings`: the launchers whose own ping changes. Empty when nothing changes. */
export function changeSentence(g: Guild, s: Section, f: SectionForm, pings: { name: string; roleId: string }[] = []): string {
  const ping = f.ping === "none" ? "pinging nobody" : f.ping === "own" ? (pings.length ? "with a role per launcher" : "pinging nobody") : f.ping ? `pinging ${pinged(g, f.ping)}` : "pinging one role";
  const picked = s.launchers.filter((l) => f.launchers.includes(l.id)).map(shortName);
  if (!s.on) {
    if (!f.channelId) return "Pick a channel to turn it on.";
    return `Turns on ${sectionName(s)} in ${named(g, f.channelId)} with ${picked.length === 1 ? picked[0] : picked.length === s.launchers.length ? "all launchers" : `${picked.length} launchers`}, ${ping}.`;
  }
  const now = sectionForm(s);
  const parts: string[] = [];
  if (f.channelId !== now.channelId && f.channelId) parts.push(`moves posts to ${named(g, f.channelId)}`);
  else if (scattered(s)) parts.push(`moves every launcher to ${named(g, f.channelId)}`);
  const added = s.launchers.filter((l) => !l.on && f.launchers.includes(l.id)).map(shortName);
  const removed = s.launchers.filter((l) => l.on && !f.launchers.includes(l.id)).map(shortName);
  if (added.length) parts.push(`adds ${some(added)}`);
  if (removed.length) parts.push(`removes ${some(removed)}`);
  if (f.ping !== now.ping && f.ping !== "own") parts.push(f.ping === "none" ? "stops the pings" : f.ping ? `pings ${pinged(g, f.ping)}` : "pings one role");
  for (const p of pings.slice(0, 2)) parts.push(p.roleId ? `pings ${pinged(g, p.roleId)} for ${p.name}` : `stops ${p.name}’s ping`);
  if (pings.length > 2) parts.push(`changes ${pings.length - 2} more launcher pings`);
  if (f.reminderHours !== now.reminderHours) parts.push(f.reminderHours ? `reminds ${f.reminderHours} hours before the end` : "turns the reminder off");
  if (f.reminderHours !== 0 && f.reminderPing !== now.reminderPing) parts.push(f.reminderPing ? "pings with the reminder" : "stops pinging with the reminder");
  if (f.postCurrent === "yes") parts.push("posts the games that are free now");
  if (parts.length === 0 || (parts.length === 1 && scattered(s) && same(withoutPost(f), now))) return "";
  return sentenceOf(parts);
}

/** What a Deals Board save will do, in one sentence. Empty when nothing changes. */
export function dealsSentence(g: Guild, f: DealsForm): string {
  const d = g.dealsBoard;
  const now = dealsForm(d);
  const how = f.style === "board" ? "one board" : "a post for each deal";
  if (!d.on) return f.channelId ? `Turns on deals in ${named(g, f.channelId)} with ${how}, ${f.roleId ? `pinging ${pinged(g, f.roleId)}` : "pinging nobody"}.` : "Pick a channel to turn it on.";
  const parts: string[] = [];
  if (f.channelId !== now.channelId && f.channelId) parts.push(`moves deals to ${named(g, f.channelId)}`);
  if (f.style !== now.style) parts.push(`changes to ${how}`);
  if (f.roleId !== now.roleId) parts.push(f.roleId ? `pings ${pinged(g, f.roleId)}` : "stops the pings");
  if (f.roleId && !same(f.pingStores, now.pingStores)) parts.push(f.pingStores.length === DEAL_STORES.length ? "pings for every launcher" : f.pingStores.length ? `pings for ${some(DEAL_STORES.filter((s) => f.pingStores.includes(s)).map((s) => DEAL_STORE_NAME[s]))} only` : "pings for no launcher");
  if (f.roleId && f.pingEveryHours !== now.pingEveryHours) parts.push(`pings at most every ${f.pingEveryHours} hours`);
  return sentenceOf(parts);
}

/** True when the section itself has something to save; a launcher's own ping is a save of its own. */
export function sectionNeedsSave(s: Section, f: SectionForm): boolean {
  if (!s.on) return true;
  const now = sectionForm(s);
  return !same({ ...f, ping: f.ping === "own" ? now.ping : f.ping }, now);
}

// ---- facts and differences in plain words ----

export type Fact = { label: string; value: string };

const list = (names: string[]) => (names.length ? names.join(", ") : "None");

function pingText(g: Guild, ping: Ping): string {
  return ping === "none" || ping === "" ? "Nobody" : ping === "own" ? "A role per launcher" : roleName(g, ping);
}

export function sectionFacts(g: Guild, s: Section, f: SectionForm): Fact[] {
  return [
    { label: "Channel", value: f.channelId ? channelName(g, f.channelId) : s.on ? "No channel" : "Off" },
    { label: "Launchers", value: list(s.launchers.filter((l) => f.launchers.includes(l.id)).map((l) => cleanName(l.name))) },
    { label: "Ping", value: pingText(g, f.ping) },
    { label: "Ending-soon reminder", value: f.reminderHours ? `${REMINDER_LABEL[f.reminderHours] ?? `${f.reminderHours} hours before`}${f.reminderPing ? ", with a ping" : ", no ping"}` : "Off" },
  ];
}

export function dealsFacts(g: Guild, f: DealsForm): Fact[] {
  return [
    { label: "Channel", value: f.channelId ? channelName(g, f.channelId) : "Off" },
    { label: "Style", value: STYLE_LABEL[f.style as "posts"] ?? f.style },
    { label: "Ping", value: pingText(g, f.roleId) },
    { label: "Launchers that ping", value: f.pingStores.length === DEAL_STORES.length ? "All" : list(DEAL_STORES.filter((d) => f.pingStores.includes(d)).map((d) => DEAL_STORE_NAME[d])) },
    { label: "Time between pings", value: `At least ${f.pingEveryHours} hours` },
  ];
}

export type Difference = { label: string; mine: string; now: string };
export function differences(mine: Fact[], now: Fact[]): Difference[] {
  return mine.flatMap((m, i) => (now[i] && now[i].value !== m.value ? [{ label: m.label, mine: m.value, now: now[i].value }] : []));
}

export function nothingSetUp(g: Guild): boolean {
  return !g.dealsBoard.on && g.sections.every((s) => !s.on);
}

/** The distinct channels free games post in, as they would be with one section moved to `channelId`. */
export function alertChannels(g: Guild, move?: { section: string; channelId: string }): string[] {
  const out = new Set<string>();
  for (const s of g.sections) {
    if (s.id === move?.section) continue;
    for (const l of s.launchers) if (l.on && l.channelId) out.add(l.channelId);
  }
  if (move?.channelId) out.add(move.channelId);
  return [...out];
}

/** True when a section's launchers post in more than one channel (possible with the older commands). */
export function scattered(s: Section): boolean {
  return new Set(s.launchers.filter((l) => l.on).map((l) => l.channelId)).size > 1;
}

/** `row`: the Home row it belongs to. `fix`: what to pick again. */
export type Problem = { row: string; where: string; text: string; fix: "channel" | "role" };

/** What needs fixing: settings whose channel or role the bot says it can't use, with the bot's own reason. */
export function problems(g: Guild): Problem[] {
  const out = new Map<string, Problem>();
  const add = (row: string, where: string, text: string, fix: Problem["fix"]) => out.set(`${row}|${text}`, { row, where, text, fix });
  const channel = (row: string, where: string, id: string | null) => {
    if (!id) return;
    const c = g.channels.find((x) => x.id === id);
    if (!c) add(row, where, "Its channel was deleted, or you can’t see it.", "channel");
    else if (!c.canPost) add(row, where, c.reason ? fromBot(c.reason) : `BunnyNexus can’t post in ${channelName(g, id)}.`, "channel");
  };
  const role = (row: string, where: string, id: string | null) => {
    if (!id) return;
    const r = g.roles.find((x) => x.id === id);
    if (!r) add(row, where, "Its ping role was deleted.", "role");
    else if (!r.canPing) add(row, where, r.reason ? fromBot(r.reason) : `BunnyNexus can’t ping ${roleName(g, id)}.`, "role");
  };
  for (const s of g.sections)
    for (const l of s.launchers)
      if (l.on) {
        channel(s.id, s.name, l.channelId);
        role(s.id, s.name, l.roleId);
      }
  if (g.dealsBoard.on) {
    channel("deals", "Deals Board", g.dealsBoard.channelId);
    role("deals", "Deals Board", g.dealsBoard.roleId);
  }
  if (g.rolePicker) channel("roles", "Role Picker", g.rolePicker.channelId);
  return [...out.values()];
}

/** One role on the role picker, as the bot labels it. `logos`: launchers; `more`: the words after them. */
export type Choosable = { role: Role; name: string; logos: string[]; more: string };

/** The ping roles in use: those the role picker offers, and those it leaves out, with why. */
export function pickerRoles(g: Guild): { offered: Choosable[]; left: { role: Role; why: string }[]; deals: boolean } {
  const uses = new Map<string, Launcher[]>();
  for (const s of g.sections) for (const l of s.launchers) if (l.on && l.roleId) uses.set(l.roleId, [...(uses.get(l.roleId) ?? []), l]);
  const d = g.dealsBoard.on ? g.dealsBoard.roleId : null;
  const of = (id: string) => g.roles.find((r) => r.id === id);
  const offered: Choosable[] = [];
  for (const [id, launchers] of uses) {
    const role = of(id);
    if (!role?.pickable) continue;
    const ids = launchers.map((l) => l.id);
    const whole = g.sections.filter((s) => s.launchers.every((l) => OPT_IN.has(l.id) || ids.includes(l.id)));
    const covers = whole.length > 0 && ids.every((i) => whole.some((s) => s.launchers.some((l) => l.id === i)));
    const all = covers && whole.length === g.sections.length;
    offered.push({ role, name: all ? "All free games" : covers ? whole.map((s) => s.name).join(" + ") : launchers.map((l) => cleanName(l.name)).join(", "), logos: ids.filter((i) => i !== "other"), more: all ? "Every launcher and platform" : "" });
  }
  const dealsRole = d ? of(d) : undefined;
  if (dealsRole?.pickable && !uses.has(dealsRole.id)) offered.push({ role: dealsRole, name: "Game deals", logos: [...DEAL_STORES], more: "75% off or more on well-reviewed games" });
  const left = [...new Set([...uses.keys(), ...(d ? [d] : [])])].flatMap((id) => {
    const role = of(id);
    return role && !role.pickable ? [{ role, why: role.reason ? cleanName(fromBot(role.reason), 400) : "It gives permissions, opens channels, or is above BunnyNexus’s own role." }] : [];
  });
  return { offered, left, deals: !!dealsRole?.pickable };
}

/** The four ping roles Set Up Everything makes. */
export const SETUP_ROLES = ["Free Games: Major PC", "Free Games: Indie PC", "Free Games: Console", "Free Games: Mobile"] as const;

/** What the bot's answer says was made before Discord stopped answering. */
export function partsOf(message: string): { made: string[] } {
  const made = /Created so far: (.+?); (?:some|no) settings/.exec(message)?.[1];
  return { made: made ? made.split(", ").map((m) => (m === "#Free Games" ? "Free Games category" : cleanName(m))) : [] };
}

/** Set Up Everything's channels and roles that weren't made this time: those already here, and those still missing. */
export function setupLeft(g: Guild, made: string[], deals: boolean): { existing: string[]; missing: string[] } {
  const wanted = ["#free-games", ...SETUP_ROLES.map((r) => `@${r}`), ...(deals ? ["#deals", "@Deals"] : [])];
  const here = new Set([...g.channels.map((c) => `#${c.name}`), ...g.roles.map((r) => `@${r.name}`)]);
  const left = wanted.filter((x) => !made.includes(x));
  return { existing: left.filter((x) => here.has(x)), missing: left.filter((x) => !here.has(x)) };
}
