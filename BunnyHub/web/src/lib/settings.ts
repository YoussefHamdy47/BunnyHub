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

export const TABS = [
  { path: "", label: "Overview" },
  { path: "/free-games", label: "Free Games" },
  { path: "/deals", label: "Deals Board" },
  { path: "/roles", label: "Roles" },
  { path: "/setup", label: "Set Up Everything" },
] as const;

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

// ---- facts and differences in plain words ----

export type Fact = { label: string; value: string };

const list = (names: string[]) => (names.length ? names.join(", ") : "None");

function pingText(g: Guild, ping: Ping): string {
  return ping === "none" || ping === "" ? "No ping" : ping === "own" ? "Each launcher’s own" : roleName(g, ping);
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

export type Problem = { where: string; text: string; tab: string };

/** What needs fixing: settings whose channel or role the bot says it can't use, with the bot's own reason. */
export function problems(g: Guild): Problem[] {
  const out = new Map<string, Problem>();
  const add = (where: string, text: string, tab: string) => out.set(`${where}|${text}`, { where, text, tab });
  const channel = (where: string, id: string | null, tab: string) => {
    if (!id) return;
    const c = g.channels.find((x) => x.id === id);
    if (!c) add(where, "Its channel was deleted, or you can’t see it.", tab);
    else if (!c.canPost) add(where, c.reason ?? `BunnyNexus can’t post in ${channelName(g, id)}.`, tab);
  };
  const role = (where: string, id: string | null, tab: string) => {
    if (!id) return;
    const r = g.roles.find((x) => x.id === id);
    if (!r) add(where, "Its ping role was deleted.", tab);
    else if (!r.canPing) add(where, r.reason ?? `BunnyNexus can’t ping ${roleName(g, id)}.`, tab);
  };
  for (const s of g.sections)
    for (const l of s.launchers)
      if (l.on) {
        channel(s.name, l.channelId, "/free-games");
        role(s.name, l.roleId, "/free-games");
      }
  if (g.dealsBoard.on) {
    channel("Deals Board", g.dealsBoard.channelId, "/deals");
    role("Deals Board", g.dealsBoard.roleId, "/deals");
  }
  if (g.rolePicker) channel("Role picker", g.rolePicker.channelId, "/roles");
  return [...out.values()];
}

/** The roles in use for free games: those the role picker can hand out, and those it can't. */
export function pickerRoles(g: Guild): { offered: Role[]; left: Role[] } {
  const ids = new Set(g.sections.flatMap((s) => s.launchers.filter((l) => l.on && l.roleId).map((l) => l.roleId!)));
  const used = g.roles.filter((r) => ids.has(r.id));
  return { offered: used.filter((r) => r.pickable), left: used.filter((r) => !r.pickable) };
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
