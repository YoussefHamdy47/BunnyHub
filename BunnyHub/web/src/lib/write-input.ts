import { z } from "zod";
import type { Guild } from "@/server/bot-api/schemas";
import { COOLDOWNS, DEAL_STORES, POST_CURRENT, SECTION_IDS, STYLES } from "./settings";

/**
 * What a settings page may ask for. Strict: an unknown field, a wrong type or a value outside the form's choices is
 * refused before the bot is asked. The bot checks everything again.
 */
const snowflake = z.string().regex(/^[0-9]{17,20}$/);
const slug = z.string().regex(/^[a-z0-9][a-z0-9-]{0,39}$/);
const once = (v: string[]) => new Set(v).size === v.length;

export const Change = z.discriminatedUnion("kind", [
  z
    .strictObject({
      kind: z.literal("section.save"),
      section: z.enum(SECTION_IDS),
      channelId: snowflake,
      roleId: snowflake.nullable(),
      launchers: z.array(slug).min(1).max(12).refine(once),
      reminderHours: z.union([z.literal(0), z.literal(6), z.literal(24)]),
      reminderPing: z.boolean(),
      keepLauncherPings: z.boolean(),
      postCurrent: z.enum(POST_CURRENT),
    })
    .refine((c) => !(c.reminderPing && c.reminderHours === 0))
    .refine((c) => !(c.keepLauncherPings && c.roleId !== null)),
  z.strictObject({ kind: z.literal("section.off"), section: z.enum(SECTION_IDS) }),
  z.strictObject({ kind: z.literal("launcher.ping"), launcher: slug, roleId: snowflake.nullable() }),
  z.strictObject({
    kind: z.literal("deals.save"),
    channelId: snowflake,
    style: z.enum(STYLES),
    roleId: snowflake.nullable(),
    pingStores: z.array(z.enum(DEAL_STORES)).max(DEAL_STORES.length).refine(once),
    pingEveryHours: z.union(COOLDOWNS.map((h) => z.literal(h)) as [z.ZodLiteral<6>, z.ZodLiteral<12>, z.ZodLiteral<24>]),
  }),
  z.strictObject({ kind: z.literal("deals.off") }),
  z.strictObject({ kind: z.literal("deals.auto") }),
  z.strictObject({ kind: z.literal("picker.post"), channelId: snowflake }),
  z.strictObject({ kind: z.literal("setup"), reuseExisting: z.boolean() }),
]);
export type Change = z.infer<typeof Change>;

export const WriteInput = z.strictObject({
  guildId: snowflake,
  /** The settings' version the page shows (section 7.5). */
  v: z.string().regex(/^[0-9a-f]{32}$/),
  csrf: z.string().max(64),
  /** One per click: the same one is never run twice. */
  submit: z.uuid(),
  change: Change,
});
export type WriteInput = z.infer<typeof WriteInput>;

/** What the page is told. `message` is the bot's own words where there are any. */
export type Outcome =
  | { kind: "saved"; message: string; guild: Guild }
  | { kind: "conflict"; guild: Guild }
  /** Discord failed partway: what was made, and the settings now when the bot could read them. */
  | { kind: "partial"; message: string; guild: Guild | null }
  | { kind: "refused"; message: string }
  /** Nothing was changed; trying again is safe. */
  | { kind: "later"; message: string }
  | { kind: "limited"; retryAfter: number }
  | { kind: "paused"; message: string }
  | { kind: "restarting" }
  | { kind: "still_saving" }
  /** Sent, but no answer: the page must reload the real settings. */
  | { kind: "unknown" }
  | { kind: "reauth" }
  | { kind: "login" }
  | { kind: "forbidden"; message: string }
  | { kind: "duplicate" }
  | { kind: "blocked"; message: string };
