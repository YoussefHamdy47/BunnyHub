import type { Access } from "@/server/bot-api/schemas";

/**
 * What a Console page entry is shown as (contract v8): one short label, then a date line under it. Every card uses
 * this, so the labels look the same everywhere:
 *
 * | access                                   | label                        | date line under it                 |
 * | ---------------------------------------- | ---------------------------- | ---------------------------------- |
 * | in-game item (any access)                | In-game item                 | Until {date}, when it ends         |
 * | free                                     | Free                         | Until {date}, when it ends         |
 * | subscription, PS Plus Essential          | Free with PS Plus Essential  | the page's line (Until {claim day})|
 * | subscription, PS Plus Extra / Premium    | With PS Plus Extra / Premium | the page's line, if any            |
 * | subscription, Game Pass (or a plan)      | With Game Pass               | the page's line (From {day})       |
 * | trial needing a plan (Free Play Days)    | With Game Pass Essential     | Until {date}                       |
 * | trial anyone can play                    | Free to try                  | Until {date}                       |
 * | unknown, or a kind this site doesn't know| Giveaway                     |                                    |
 *
 * A date with a known time shows it ("Until Tue 8 Dec, 10 am PT"); a day-only date doesn't ("Until Sun 6 Dec").
 * "Free" is said only for `free`, Essential's monthly games (claimed and kept with the membership) and trials anyone
 * can play. Nothing else that needs a membership reads as free.
 */
export type ConsoleLabel = { text: string; sub: string | null };

type Options = { item?: boolean; exact?: boolean; /** The date line when the access has no end of its own. */ line?: string | null };

const PS_PLUS = /^ps-plus-(essential|extra|premium)$/;

export function consoleLabel(access: Access, { item = false, exact = false, line = null }: Options = {}): ConsoleLabel {
  const until = access.until ? `Until ${pacific(access.until, exact)}` : null;
  if (item) return { text: "In-game item", sub: until ?? line };
  const service = access.service;
  switch (access.kind) {
    case "free":
      return { text: "Free", sub: until ?? line };
    case "subscription": {
      if (!service) return { text: "Needs a subscription", sub: until ?? line };
      const ps = PS_PLUS.exec(service.id);
      return { text: ps?.[1] === "essential" ? `Free with ${service.name}` : `With ${service.name}`, sub: until ?? line };
    }
    case "trial":
      return { text: service ? `With ${service.name}` : "Free to try", sub: until ?? line };
    default:
      return { text: "Giveaway", sub: null };
  }
}

/**
 * Xbox states its times in Pacific time. A day-only end ("until Sunday, December 6") shows the date and no time;
 * an exact one shows the time too: "Tue 8 Dec, 10 am PT" (minutes only when they aren't :00).
 */
export function pacific(iso: string, exact: boolean): string {
  const d = new Date(iso);
  const day = d.toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "America/Los_Angeles" });
  if (!exact) return day;
  // "10 am" on the hour, "9:30 am" otherwise.
  const time = d.toLocaleTimeString("en-US", { hour: "numeric", minute: "2-digit", timeZone: "America/Los_Angeles" }).toLowerCase().replace(":00 ", " ");
  return `${day}, ${time} PT`;
}

/** "Sun 6 Dec" from a plain date ("2026-12-06"). */
export function plainDay(date: string): string {
  return new Date(`${date}T12:00:00Z`).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" });
}
