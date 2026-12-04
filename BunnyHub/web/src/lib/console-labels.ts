import type { Access } from "@/server/bot-api/schemas";

/**
 * What a Console page entry is shown as (contract v8), exactly as the owner set it:
 *
 * | access                                   | label                                   | line under it      |
 * | ---------------------------------------- | --------------------------------------- | ------------------ |
 * | in-game item (any access)                | In-game item                            |                    |
 * | free                                     | Free                                    |                    |
 * | subscription, PS Plus Essential          | Free with PS Plus Essential             |                    |
 * | subscription, PS Plus Extra / Premium    | With PS Plus Extra / With PS Plus Premium |                  |
 * | subscription, Game Pass (or a plan)      | With Game Pass / With Game Pass Ultimate |                   |
 * | trial needing a plan (Free Play Days)    | With Game Pass Essential                | Try until {date}   |
 * | trial anyone can play                    | Free to try until {time}                |                    |
 * | unknown, or a kind this site doesn't know | Giveaway                               |                    |
 *
 * "Free" is said only for `free`, Essential's monthly games (claimed and kept with the membership) and trials anyone
 * can play. Nothing that needs a membership to play is "free" except PS Plus Essential's monthly games, and that
 * always names the membership.
 */
export type ConsoleLabel = { text: string; sub: string | null };

type Options = { item?: boolean; exact?: boolean };

const PS_PLUS = /^ps-plus-(essential|extra|premium)$/;

export function consoleLabel(access: Access, { item = false, exact = false }: Options = {}): ConsoleLabel {
  if (item) return { text: "In-game item", sub: null };
  const service = access.service;
  switch (access.kind) {
    case "free":
      return { text: "Free", sub: null };
    case "subscription": {
      if (!service) return { text: "Needs a subscription", sub: null };
      const ps = PS_PLUS.exec(service.id);
      if (ps) return { text: ps[1] === "essential" ? `Free with ${service.name}` : `With ${service.name}`, sub: null };
      return { text: `With ${service.name}`, sub: null };
    }
    case "trial": {
      const until = access.until ? pacific(access.until, exact) : null;
      if (service) return { text: `With ${service.name}`, sub: until ? `Try until ${until}` : null };
      return { text: until ? `Free to try until ${until}` : "Free to try", sub: null };
    }
    default:
      return { text: "Giveaway", sub: null };
  }
}

/**
 * Xbox states its times in Pacific time. A day-only end ("until Sunday, December 6") shows the date and no time;
 * an exact one shows the time too: "Tue 8 Dec, 10:00 am PT".
 */
export function pacific(iso: string, exact: boolean): string {
  const d = new Date(iso);
  const day = d.toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "America/Los_Angeles" });
  if (!exact) return day;
  const time = d.toLocaleTimeString("en-US", { hour: "numeric", minute: "2-digit", timeZone: "America/Los_Angeles" }).toLowerCase();
  return `${day}, ${time} PT`;
}

/** "Sun 6 Dec" from a plain date ("2026-12-06"). */
export function plainDay(date: string): string {
  return new Date(`${date}T12:00:00Z`).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" });
}
