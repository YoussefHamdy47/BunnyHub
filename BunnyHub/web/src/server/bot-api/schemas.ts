import { z } from "zod";
import { plainTitle } from "@/lib/titles";

/**
 * zod schemas for Bot API contract v6 (contract/, section 5.4.1), one per response shape. Objects are strict: a
 * field the contract doesn't have, a missing one or a wrong type makes the whole response an error, never a
 * half-parsed page. Every URL must be https (section 9.1: no javascript: links). test/contract.test.ts parses every
 * fixture and some hostile variants.
 */
export const CONTRACT_VERSION = 8;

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
/** What a deleted person is called in a server's history. */
const DELETED_USER = "Deleted user";
const slug = z.string().regex(/^[a-z0-9][a-z0-9_-]{0,39}$/);
const text = z.string().max(10_000);
/** A game's title, shown without ™ and ® (lib/titles.ts). */
const title = text.transform(plainTitle);
const count = z.number().int().nonnegative();
const detailsId = z.string().regex(/^(steam|epic|gog|fanatical|playstation|xbox|nintendo|other):[A-Za-z0-9._:-]{1,80}$/);

const country = z.string().regex(/^[A-Z]{2}$/);
/** How a game is had (contract v6). An open set: a kind this site doesn't know reads as "unknown", never as free. */
const Access = z.strictObject({ kind: z.string().min(1).max(40), service: z.strictObject({ id: slug, name: text }).nullable(), until: instant.nullable() });
export type Access = z.infer<typeof Access>;
const regions = z.strictObject({ blocked: z.array(country).max(300), only: z.array(country).max(300) });

// ---- public reads ----

export const FreeGame = z.strictObject({
  id,
  title,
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
  popularity: count.nullable(),
  postTitle: title,
  description: text,
  regions,
  checkoutUrl: httpsUrl.nullable(),
  postedAt: instant.nullable(),
  bonus: z.boolean(),
  keyGiveaway: z.boolean(),
  poweredBy: text,
  rating: z.strictObject({ percent: z.number().int().min(0).max(100), reviews: count, label: text }).nullable(),
  mobile: z.array(z.strictObject({ store: slug, label: text, emoji: httpsUrl.nullable(), url: httpsUrl, endsAt: instant, regions })).max(4),
  art: z.array(httpsUrl).max(4),
  // contract v6
  publicId: z.string().regex(/^[a-z2-7]{10}$/).nullable(),
  /** An open set: a kind this site doesn't know reads as "unknown", never as free. */
  access: Access,
  mature: z.strictObject({ level: z.enum(["mature", "adult"]) }).nullable(),
  claimSponsored: z.boolean(),
  // contract v7: free before: the latest earlier giveaway of this game, in any store, and when it ended.
  repeat: z.strictObject({ store: z.strictObject({ id: slug, name: text }), endedAt: instant.nullable() }).nullable(),
});
export const FreeList = z.strictObject({ updatedAt: instant.nullable(), loading: z.boolean(), games: z.array(FreeGame) });

export const Deal = z.strictObject({
  id,
  title,
  store: z.strictObject({ id: slug, name: text }),
  priceCents: count,
  normalCents: count,
  percentOff: z.number().int().min(0).max(100),
  rating: text.nullable(),
  endsAt: instant.nullable(),
  url: httpsUrl,
  detailsId: detailsId.nullable(),
  genres: z.array(text).max(3),
  image: httpsUrl.nullable(),
  popularity: count.nullable(),
  /** Contract v8: only when the price needs a membership (a subscription); absent otherwise. */
  access: Access.optional(),
});
export const DealList = z.strictObject({ updatedAt: instant.nullable(), loading: z.boolean(), currency: z.string().regex(/^[A-Z]{3}$/), deals: z.array(Deal) });

// Contract v8: the Console page's parts.
const PsTier = z.strictObject({
  tier: z.enum(["essential", "extra", "premium"]),
  month: text,
  from: z.iso.date().nullable(),
  until: z.iso.date().nullable(),
  url: httpsUrl.nullable(),
  games: z.array(z.strictObject({ name: title, platforms: z.array(text), image: httpsUrl.nullable(), description: text.nullable(), url: httpsUrl.nullable(), access: Access })).max(60),
});
const ConsoleItem = z.strictObject({ id, title, platforms: z.array(text).max(6), endsAt: instant.nullable(), image: httpsUrl.nullable(), url: httpsUrl, access: Access });
const shelfGame = { id, title, image: httpsUrl.nullable(), cover: httpsUrl.nullable(), genre: text.nullable(), url: httpsUrl, access: Access };

export const Console = z.strictObject({
  updatedAt: instant.nullable(),
  loading: z.boolean(),
  psPlus: z
    .strictObject({
      month: text,
      from: z.iso.date().nullable(),
      until: z.iso.date().nullable(),
      url: httpsUrl.nullable(),
      image: httpsUrl.nullable(),
      games: z.array(z.strictObject({ name: title, platforms: z.array(text), image: httpsUrl.nullable(), description: text.nullable(), url: httpsUrl.nullable() })).max(40),
    })
    .nullable(),
  gamePass: z.array(z.strictObject({ id, title, image: httpsUrl.nullable(), genre: text.nullable(), url: httpsUrl, addedAt: instant })).max(60),
  // Contract v8: the Console page. The two fields above are deprecated.
  sources: z.array(z.strictObject({ id: slug, label: text, updatedAt: instant.nullable(), stale: z.boolean() })).max(40),
  playstation: z.strictObject({ psPlus: z.array(PsTier).max(6), items: z.array(ConsoleItem).max(100), deals: z.array(Deal).max(50) }),
  xbox: z.strictObject({
    gamePass: z.strictObject({
      leaving: z.array(z.strictObject({ ...shelfGame, leavingOn: z.iso.date().nullable() })).max(60),
      coming: z.array(z.strictObject({ ...shelfGame, comingOn: z.iso.date().nullable() })).max(60),
      added: z.array(z.strictObject({ ...shelfGame, addedAt: instant.nullable() })).max(60),
    }),
    freePlayDays: z
      .strictObject({
        from: z.iso.date(),
        until: z.iso.date(),
        url: httpsUrl.nullable(),
        backupUrl: httpsUrl.nullable(),
        games: z.array(z.strictObject({ title, url: httpsUrl.nullable(), image: httpsUrl.nullable(), endsAt: instant, endsAtExact: z.boolean(), access: Access })).max(40),
      })
      .nullable(),
    items: z.array(ConsoleItem).max(100),
    deals: z.array(Deal).max(50),
  }),
  switch: z.strictObject({ items: z.array(ConsoleItem).max(100) }),
});

export const Stats = z.strictObject({ servers: count, members: count, month: z.strictObject({ games: count, worth: text }) });

export const Commands = z.strictObject({ commands: z.array(z.strictObject({ usage: text, description: text })) });

export const GameDetails = z.strictObject({
  id: detailsId,
  title,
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
  mature: z.strictObject({ violence: z.boolean(), sexual: z.boolean(), horror: z.boolean(), level: z.enum(["none", "mature", "adult"]).nullable() }),
  languages: z.strictObject({ shown: z.array(text).max(10), more: count }),
  controller: z.enum(["full", "partial"]).nullable(),
  links: z.strictObject({ store: httpsUrl.nullable() }),
});

/** GET /public/free/{publicId} (contract v6). */
export const FreePage = z.strictObject({
  game: FreeGame,
  status: z.enum(["live", "ended"]),
  endedAt: instant.nullable(),
  kind: z.enum(["game", "key", "bonus"]),
  slug: z.string().regex(/^[a-z0-9]+(-[a-z0-9]+)*$/).max(60),
  details: GameDetails.nullable(),
  others: z.array(FreeGame).max(20),
});

export const Health = z.strictObject({ discord: z.boolean(), mongo: z.boolean() });

// ---- login and sessions ----

export const User = z.strictObject({ id: snowflake, name: text, avatar: httpsUrl.nullable() });
export const Exchange = z.strictObject({ sessionToken: z.string().regex(/^[A-Za-z0-9_-]{43}$/), expiresAt: instant, user: User });
export const Session = z.strictObject({ user: User, expiresAt: instant });

// ---- servers you manage ----

export const GuildList = z.strictObject({
  guilds: z.array(z.strictObject({ id: snowflake, name: text, icon: httpsUrl.nullable(), owner: z.boolean(), botPresent: z.boolean(), permission: z.enum(["owner", "administrator", "manage_server"]) })),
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
  changes: z.array(z.strictObject({ at: instant, userId: z.union([snowflake, z.literal(DELETED_USER)]), name: text, action: z.string().regex(/^[a-z0-9.-]{1,64}$/), summary: text })),
});
export type Guild = z.infer<typeof Guild>;

export const WriteResult = z.strictObject({ message: text, guild: Guild });

// ---- your own things ----

export const Alerts = z.strictObject({
  v: z.string().regex(/^[0-9a-f]{32}$/),
  enabled: z.boolean(),
  state: z.enum(["off", "pending", "on"]),
  sections: z.array(slug),
  /** Advice: the bot decides when it saves. */
  full: z.boolean(),
  perDay: z.number().int().positive(),
  /** Null when it isn't known. */
  sentToday: count.nullable(),
  pendingUntil: instant.nullable(),
});
export const AlertsWrite = z.strictObject({ message: text, alerts: Alerts });
/** `alerts` is null when they couldn't be read back; DMs are off either way. */
export const AlertsOff = z.strictObject({ message: text, alerts: Alerts.nullable(), stillSending: count });
export const Message = z.strictObject({ message: text });
export const MeData = z.strictObject({
  user: User,
  dmAlerts: Alerts.nullable(),
  studyTimer: z.boolean(),
  pastSemesters: count,
  promoPrefs: z.boolean(),
  sessions: count,
  logins: z.array(z.strictObject({ loggedInAt: instant, lastSeen: instant, current: z.boolean() })).max(20),
  kept: text,
});
export const MeDataDeleted = z.strictObject({ dmAlerts: z.boolean(), studyTimer: z.boolean(), pastSemesters: count, promoPrefs: z.boolean(), sessions: count, dmMessages: count, renamed: count, stillSending: count });
/** Everything stored about the person, for their own file; only its outline is fixed. */
const record = z.record(z.string(), z.unknown());
export const MeExport = z.strictObject({
  exportedAt: instant,
  user: record,
  dmAlerts: record.nullable(),
  dmMessages: z.array(record),
  dmMessageEdits: z.array(record),
  studyAccount: record.nullable(),
  studyTimer: record.nullable(),
  pastSemesters: z.array(record),
  promoPreferences: record.nullable(),
  sessions: z.array(record),
  serverChanges: z.array(record),
  otherRecords: z.array(record),
});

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
  /** On a conflict about your own DMs. */
  alerts: Alerts.optional(),
  reason: z.string().regex(/^[a-z_]{1,40}$/).optional(),
});
export type ApiError = z.infer<typeof ApiError>;

export type FreeGame = z.infer<typeof FreeGame>;
export type FreeList = z.infer<typeof FreeList>;
export type FreePage = z.infer<typeof FreePage>;
export type GameDetails = z.infer<typeof GameDetails>;
export type Stats = z.infer<typeof Stats>;
export type Deal = z.infer<typeof Deal>;
export type DealList = z.infer<typeof DealList>;
export type Console = z.infer<typeof Console>;
export type Commands = z.infer<typeof Commands>;
export type Session = z.infer<typeof Session>;
export type GuildList = z.infer<typeof GuildList>;
export type Alerts = z.infer<typeof Alerts>;
export type MeData = z.infer<typeof MeData>;
