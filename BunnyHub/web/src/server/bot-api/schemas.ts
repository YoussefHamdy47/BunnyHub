import { z } from "zod";

/**
 * zod schemas for Bot API contract v1 (contract/, section 5.4.1), one per response shape. Objects are strict: a
 * field the contract doesn't have, a missing one or a wrong type makes the whole response an error, never a
 * half-parsed page. Every URL must be https (section 9.1: no javascript: links). test/contract.test.ts parses every
 * fixture and some hostile variants.
 */
export const CONTRACT_VERSION = 1;

const httpsUrl = z.string().max(2048).refine((v) => {
  try {
    const u = new URL(v);
    return u.protocol === "https:" && u.hostname.length > 0 && u.username === "" && u.password === "";
  } catch {
    return false;
  }
}, { message: "must be an https URL" });

const instant = z.iso.datetime({ offset: false });
const id = z.string().min(1).max(200);
const snowflake = z.string().regex(/^[0-9]{17,20}$/);
const slug = z.string().regex(/^[a-z0-9][a-z0-9_-]{0,39}$/);
const text = z.string().max(10_000);
const count = z.number().int().nonnegative();
const detailsId = z.string().regex(/^(steam|epic|gog|fanatical|playstation|xbox|nintendo|other):[A-Za-z0-9._:-]{1,80}$/);

// ---- public reads ----

export const FreeGame = z.strictObject({
  id,
  title: text,
  store: z.strictObject({ id: slug, name: text, emoji: httpsUrl.nullable() }),
  section: slug,
  platforms: text.nullable(),
  worth: text.nullable(),
  endsAt: instant.nullable(),
  endEstimated: z.boolean(),
  image: httpsUrl.nullable(),
  claimUrl: httpsUrl.nullable(),
  horror: z.boolean(),
  detailsId: detailsId.nullable(),
  genres: z.array(text).max(3),
});
export const FreeList = z.strictObject({ updatedAt: instant.nullable(), loading: z.boolean(), games: z.array(FreeGame) });

export const Deal = z.strictObject({
  id,
  title: text,
  store: z.strictObject({ id: slug, name: text }),
  priceCents: count,
  normalCents: count,
  percentOff: z.number().int().min(0).max(100),
  rating: text.nullable(),
  endsAt: instant.nullable(),
  url: httpsUrl,
  detailsId: detailsId.nullable(),
  genres: z.array(text).max(3),
});
export const DealList = z.strictObject({ updatedAt: instant.nullable(), loading: z.boolean(), currency: z.string().regex(/^[A-Z]{3}$/), deals: z.array(Deal) });

export const Stats = z.strictObject({ servers: count, month: z.strictObject({ games: count, worth: text }) });

export const Commands = z.strictObject({ commands: z.array(z.strictObject({ usage: text, description: text })) });

export const GameDetails = z.strictObject({
  id: detailsId,
  title: text,
  source: slug,
  updatedAt: instant,
  shortDescription: text.nullable(),
  about: z.array(text),
  genres: z.array(text).max(6),
  tags: z.array(text).max(10),
  developers: z.array(text).max(5),
  publishers: z.array(text).max(5),
  releaseDate: z.iso.date().nullable(),
  releaseText: text.nullable(),
  platforms: z.array(slug),
  screenshots: z.array(z.strictObject({ thumb: httpsUrl, full: httpsUrl })).max(8),
  trailer: z.strictObject({ poster: httpsUrl.nullable(), mp4: httpsUrl.nullable(), webm: httpsUrl.nullable(), hls: httpsUrl.nullable() }).nullable(),
  reviews: z.strictObject({ percent: z.number().int().min(0).max(100), count, summary: text.nullable() }).nullable(),
  mature: z.strictObject({ violence: z.boolean(), sexual: z.boolean(), horror: z.boolean() }),
  languages: z.strictObject({ shown: z.array(text).max(10), more: count }),
  controller: z.enum(["full", "partial"]).nullable(),
  links: z.strictObject({ store: httpsUrl.nullable() }),
});

export const Health = z.strictObject({ discord: z.boolean(), mongo: z.boolean() });

// ---- login and sessions ----

export const User = z.strictObject({ id: snowflake, name: text, avatar: httpsUrl.nullable() });
export const Exchange = z.strictObject({ sessionToken: z.string().regex(/^[A-Za-z0-9_-]{43}$/), expiresAt: instant, user: User });
export const Session = z.strictObject({ user: User, expiresAt: instant });

// ---- servers you manage ----

export const GuildList = z.strictObject({
  guilds: z.array(z.strictObject({ id: snowflake, name: text, icon: httpsUrl.nullable(), owner: z.boolean(), botPresent: z.boolean() })),
});

const Launcher = z.strictObject({ id: slug, name: text, on: z.boolean(), channelId: snowflake.nullable(), roleId: snowflake.nullable() });

export const Guild = z.strictObject({
  id: snowflake,
  name: text,
  icon: httpsUrl.nullable(),
  v: z.string().regex(/^[0-9a-f]{32}$/),
  sections: z.array(z.strictObject({
    id: slug,
    name: text,
    on: z.boolean(),
    channelId: snowflake.nullable(),
    roleId: snowflake.nullable(),
    reminderHours: z.number().int().nonnegative(),
    reminderPing: z.boolean(),
    launchers: z.array(Launcher),
  })),
  rolePicker: z.strictObject({ channelId: snowflake }).nullable(),
  dealsBoard: z.strictObject({
    on: z.boolean(),
    channelId: snowflake.nullable(),
    style: slug.nullable(),
    roleId: snowflake.nullable(),
    pingStores: z.array(slug),
    pingEveryHours: z.number().int().nonnegative(),
  }),
  channels: z.array(z.strictObject({ id: snowflake, name: text, announcement: z.boolean(), canPost: z.boolean(), reason: text.nullable() })),
  roles: z.array(z.strictObject({ id: snowflake, name: text, color: z.number().int().nonnegative(), pickable: z.boolean(), canPing: z.boolean(), reason: text.nullable() })),
  changes: z.array(z.strictObject({ at: instant, userId: snowflake, name: text, action: z.string().regex(/^[a-z0-9.-]{1,64}$/), summary: text })),
});
export type Guild = z.infer<typeof Guild>;

export const WriteResult = z.strictObject({ message: text, guild: Guild });

// ---- your own things ----

export const Alerts = z.strictObject({ enabled: z.boolean(), subscribed: z.boolean(), sections: z.array(slug) });
export const AlertsWrite = z.strictObject({ message: text, alerts: Alerts });
export const Message = z.strictObject({ message: text });
export const MeData = z.strictObject({
  user: User,
  dmAlerts: Alerts.nullable(),
  studyTimer: z.boolean(),
  pastSemesters: count,
  promoPrefs: z.boolean(),
  sessions: count,
  kept: text,
});
export const MeDataDeleted = z.strictObject({ dmAlerts: z.boolean(), studyTimer: z.boolean(), pastSemesters: count, promoPrefs: z.boolean(), sessions: count });

// ---- errors (section 5.3): one shape; 409 and Discord failures mid-write carry the settings now ----

export const ERROR_CODES = [
  "bad_request", "no_session", "forbidden", "reauth", "not_found", "conflict", "refused", "rate_limited", "busy",
  "writes_off", "discord_unavailable", "unavailable", "still_saving", "server_error", "method_not_allowed",
] as const;

export const ApiError = z.strictObject({
  error: z.enum(ERROR_CODES),
  message: text,
  retryAfter: z.number().int().nonnegative().optional(),
  guild: Guild.optional(),
});
export type ApiError = z.infer<typeof ApiError>;

export type FreeGame = z.infer<typeof FreeGame>;
export type FreeList = z.infer<typeof FreeList>;
export type Stats = z.infer<typeof Stats>;
