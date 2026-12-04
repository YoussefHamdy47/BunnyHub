import { z } from "zod";
import type { Alerts } from "@/server/bot-api/schemas";
import { SECTION_IDS } from "./settings";

/** My Alerts: what can be asked for, what is answered, and the page's own rules. Display only: the bot decides. */
export type SectionId = (typeof SECTION_IDS)[number];
export const TYPES: { id: SectionId; name: string; launchers: string[] }[] = [
  { id: "major-pc", name: "Major PC", launchers: ["epic", "steam", "gog", "ubisoft", "ea", "battlenet"] },
  { id: "other-pc", name: "Indie & other PC", launchers: ["itchio", "drm-free"] },
  { id: "console", name: "Console", launchers: ["playstation", "xbox", "nintendo"] },
  { id: "mobile", name: "Mobile", launchers: ["android", "ios"] },
];

const base = { csrf: z.string().max(64), /** One per click: the same one is never run twice. */ submit: z.uuid() };
export const AlertsInput = z.discriminatedUnion("kind", [
  z.strictObject({
    kind: z.literal("save"),
    v: z.string().regex(/^[0-9a-f]{32}$/),
    sections: z.array(z.enum(SECTION_IDS)).min(1).max(SECTION_IDS.length).refine((s) => new Set(s).size === s.length),
    ...base,
  }),
  z.strictObject({ kind: z.literal("test"), ...base }),
]);
export type AlertsInput = z.infer<typeof AlertsInput>;
export const OffInput = z.strictObject(base);

export const REASONS = ["full", "disabled", "pending", "dm_closed", "no_shared_server", "dm_unknown"] as const;
export type Reason = (typeof REASONS)[number];

export type AlertsOutcome =
  | { kind: "saved"; alerts: Alerts }
  /** Off, whatever else could be read. */
  | { kind: "off"; alerts: Alerts | null; stillSending: number }
  | { kind: "tested" }
  | { kind: "conflict"; alerts: Alerts }
  | { kind: "refused"; reason: Reason }
  /** Nothing was changed; trying again is safe. */
  | { kind: "later" }
  | { kind: "restarting" }
  | { kind: "limited"; retryAfter: number }
  | { kind: "paused"; message: string }
  | { kind: "still_saving" }
  /** Sent, but no answer: read what is there now. */
  | { kind: "unknown" }
  | { kind: "login" }
  | { kind: "duplicate" }
  | { kind: "blocked" };

export type AlertsState = { userId: string; alerts: Alerts };

export const sameTypes = (a: readonly string[], b: readonly string[]) => a.length === b.length && a.every((x) => b.includes(x));
/** In the page's order, and only types it knows. */
/** A game type named in a link, such as a game page's Get these in a DM; null for anything else. */
export const alertType = (x: string | null | undefined): SectionId | null => TYPES.find((t) => t.id === x)?.id ?? null;

/** The game page My Alerts was opened from; null for anything else, so the way back never leaves the game pages. */
export const backPath = (x: string | null | undefined): string | null => (x && /^[/]free-games[/][a-z2-7]{10}(-[a-z0-9-]{1,80})?$/.test(x) ? x : null);

export const ordered = (ids: readonly string[]): SectionId[] => TYPES.map((t) => t.id).filter((id) => ids.includes(id));
export const typeNames = (ids: readonly string[]) => TYPES.filter((t) => ids.includes(t.id)).map((t) => t.name).join(", ");

/** What was picked isn't what is saved. */
export function unsaved(a: Alerts, picked: readonly string[]): boolean {
  return a.state === "on" ? !sameTypes(a.sections, picked) : picked.length > 0;
}

export function limitLine(a: Alerts): string {
  return `At most ${a.perDay} ${a.perDay === 1 ? "DM" : "DMs"} a day, so a busy day can’t flood your DMs. Games past that aren’t sent later.${a.state === "on" && a.sentToday !== null ? ` ${a.sentToday} sent today.` : ""}`;
}

export function offText(stillSending: number): string {
  if (stillSending <= 0) return "DMs are off.";
  return stillSending === 1 ? "DMs are off. One message already being sent may still arrive." : `DMs are off. ${stillSending} messages already being sent may still arrive.`;
}

export const canceledText = (stillSending: number) => `Canceled. ${offText(stillSending)}`;

/** What a card says under its name: what is saved now, or what saving will change. */
export function cardWords(a: Alerts, id: string, checked: boolean): string | null {
  if (a.state !== "on") return null;
  if (checked !== a.sections.includes(id)) return `${checked ? "On" : "Off"} after you save`;
  if (!a.enabled) return checked ? "Picked" : null;
  return checked ? "On" : "Off";
}

/** What the page does when the DMs turn out to be something else than it showed. Picked types are never lost. */
export type Moved = { picked: SectionId[]; ask: boolean; note: string | null };
export function reconcile(shown: Alerts, seen: Alerts, picked: readonly SectionId[]): Moved {
  const mine = unsaved(shown, picked);
  const theirs = ordered(seen.sections);
  const keep: Moved = { picked: [...picked], ask: false, note: null };
  if (seen.v === shown.v && seen.state === shown.state) return keep;
  if (seen.state === "on") {
    if (mine && shown.state === "on" && sameTypes(shown.sections, theirs)) return keep;
    const note = shown.state === "on" ? (sameTypes(shown.sections, theirs) ? null : "Your game types were changed in Discord or another tab.") : "DMs were turned on in Discord or another tab.";
    if (!mine || sameTypes(picked, theirs)) return { picked: theirs, ask: false, note };
    return { picked: [...picked], ask: true, note };
  }
  const left = mine ? [...picked] : seen.state === "pending" ? theirs : [];
  if (seen.state === shown.state) return { picked: left, ask: false, note: null };
  if (seen.state === "pending") return { picked: left, ask: false, note: null };
  return { picked: left, ask: false, note: shown.state === "on" ? "DMs were turned off in Discord or another tab." : "DMs are off. The setup didn’t finish." };
}

/** The consent DM got no clear answer: what is on is what the page shows, and Turn On DMs tries again. */
export const UNCONFIRMED = "Discord gave no clear answer. Check your Discord DMs, or try again.";

export const REFUSED: Record<Reason, string> = {
  full: "DMs are full right now, so nothing was changed. Try again later.",
  disabled: "DMs are off for everyone right now, so nothing was changed.",
  pending: "Your DMs are still being set up. Try again in a minute.",
  dm_closed: "Discord says your DMs are closed for BunnyNexus.",
  no_shared_server: "You share no server with BunnyNexus, so Discord doesn’t let it DM you.",
  dm_unknown: "Discord gave no clear answer. Check your Discord DMs.",
};
