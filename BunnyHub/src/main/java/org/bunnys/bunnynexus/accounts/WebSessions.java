package org.bunnys.bunnynexus.accounts;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Updates;
import org.bson.Document;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Website logins (docs/WEBSITE_DESIGN.md sections 6.4 and 7.2). A session token is 32 random bytes, base64url (43
 * characters); only its SHA-256 is stored, as {@code _id} of a {@code WebSessions} document. Sessions last 7 days at
 * most and end after 3 idle days: {@code expiresAt} is the earlier of the two and carries the TTL index, and is also
 * checked in code because TTL deletion can lag. {@code seenAt} is written at most once every 10 minutes. A 30 s
 * cache of at most 1,000 sessions sits in front of MongoDB; logout clears both.
 *
 * <p>Audit findings 2, 5 and 9: a lookup waits at most 1.5 s for MongoDB, and after a failure the next 5 s fail at
 * once ({@link StoreUnavailable}), so an outage can't hold request threads; {@code authAt} is when the user last logged
 * in with Discord (sensitive actions want it recent); logged-out sessions stay on a 30 s revoked list so a lookup that
 * was already reading can't put them back in the cache.
 */
public class WebSessions {
    public static final String COLLECTION = "WebSessions";
    public static final Duration ABSOLUTE = Duration.ofDays(7), IDLE = Duration.ofDays(3), SEEN_EVERY = Duration.ofMinutes(10);
    public static final Duration CACHE_FOR = Duration.ofSeconds(30);
    public static final int CACHE_SIZE = 1_000;
    /** Audit finding 2: how long a lookup waits for MongoDB, and how long a failure makes the next lookups fail at once. */
    public static final Duration STORE_TIMEOUT = Duration.ofMillis(1_500), FAIL_FAST_FOR = Duration.ofSeconds(5);
    /** Audit finding 9: as long as the cache, so a session read before its logout can't outlive it. */
    public static final Duration REVOKED_FOR = CACHE_FOR;
    public static final int REVOKED_SIZE = 10_000;
    /** Section 7.2: a token that isn't 43 base64url characters is refused before any lookup. */
    public static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The highest of the permissions that put a server in the list; for display only. */
    public enum Permission {
        OWNER, ADMINISTRATOR, MANAGE_SERVER;

        public String id() { return name().toLowerCase(Locale.ROOT); }

        /** Sessions made before this was stored show Manage Server (or Owner) until the next login. */
        static Permission of(String id, boolean owner) {
            if (owner) return OWNER;
            return ADMINISTRATOR.id().equals(id) ? ADMINISTRATOR : MANAGE_SERVER;
        }
    }

    /** A server from the login, for display only (section 7.3 checks access live). */
    public record GuildRef(String id, String name, Optional<String> icon, boolean owner, Permission permission) {
        public GuildRef(String id, String name, Optional<String> icon, boolean owner) {
            this(id, name, icon, owner, Permission.of(null, owner));
        }
    }

    /** @param authAt when the user last logged in with Discord (the session's creation; a new login makes a new session) */
    public record Session(String hash, String userId, String name, Optional<String> avatar, List<GuildRef> guilds,
                          Instant createdAt, Instant seenAt, Instant expiresAt, Instant authAt) {
        public Session { guilds = List.copyOf(guilds); }
        @Override public String toString() { return "Session[user=" + userId + "]"; }

        /** Audit finding 5: logged in with Discord within {@code within} of {@code now}. */
        public boolean freshLogin(Instant now, Duration within) { return !now.isAfter(authAt.plus(within)); }
    }

    public record Created(String token, Session session) {
        @Override public String toString() { return "Created[" + session + "]"; }
    }

    private final MongoCollection<Document> sessions;
    private final Clock clock;
    private final Cache<String, Session> cache;
    private final Cache<String, Boolean> revoked;
    private volatile Instant failingUntil = Instant.MIN;

    public WebSessions(MongoCollection<Document> sessions, Clock clock) {
        var timed = sessions.withTimeout(STORE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        this.sessions = timed == null ? sessions : timed; // null only from a test double
        this.clock = clock;
        this.cache = Caffeine.newBuilder().maximumSize(CACHE_SIZE).expireAfterWrite(CACHE_FOR.toNanos(), TimeUnit.NANOSECONDS)
                .ticker(() -> { Instant n = clock.instant(); return n.getEpochSecond() * 1_000_000_000L + n.getNano(); })
                .executor(Runnable::run).build();
        this.revoked = Caffeine.newBuilder().maximumSize(REVOKED_SIZE).expireAfterWrite(REVOKED_FOR.toNanos(), TimeUnit.NANOSECONDS)
                .ticker(() -> { Instant n = clock.instant(); return n.getEpochSecond() * 1_000_000_000L + n.getNano(); })
                .executor(Runnable::run).build();
    }

    public static void ensureIndexes(MongoCollection<Document> sessions) {
        sessions.createIndex(Indexes.ascending("expiresAt"), new IndexOptions().name("ttl_expiresAt").expireAfter(0L, TimeUnit.SECONDS));
        sessions.createIndex(Indexes.ascending("userId"), new IndexOptions().name("userId"));
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean wellFormed(String token) { return token != null && TOKEN.matcher(token).matches(); }

    static Instant expiry(Instant created, Instant seen) {
        Instant absolute = created.plus(ABSOLUTE), idle = seen.plus(IDLE);
        return idle.isBefore(absolute) ? idle : absolute;
    }

    public Created create(String userId, String name, Optional<String> avatar, List<GuildRef> guilds) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        Session s = new Session(hash(token), userId, name, avatar, guilds, now, now, expiry(now, now), now);
        List<Document> list = new ArrayList<>();
        for (GuildRef g : s.guilds())
            list.add(new Document("id", g.id()).append("name", g.name()).append("icon", g.icon().orElse(null)).append("owner", g.owner())
                    .append("permission", g.permission().id()));
        sessions.insertOne(new Document("_id", s.hash()).append("userId", userId).append("name", name).append("avatar", avatar.orElse(null))
                .append("guilds", list).append("createdAt", Date.from(now)).append("seenAt", Date.from(now))
                .append("expiresAt", Date.from(s.expiresAt())).append("authAt", Date.from(now)));
        return new Created(token, s);
    }

    /**
     * The live session for {@code token}; empty for a malformed, unknown, expired or logged-out token.
     *
     * @throws StoreUnavailable when MongoDB didn't answer within 1.5 s, or failed in the last 5 s
     */
    public Optional<Session> find(String token) {
        if (!wellFormed(token)) return Optional.empty();
        String hash = hash(token);
        if (revoked.getIfPresent(hash) != null) return Optional.empty();
        Instant now = clock.instant();
        Session s = cache.getIfPresent(hash);
        if (s == null) {
            Document d = store(() -> sessions.find(Filters.eq("_id", hash)).first());
            if (d == null) return Optional.empty();
            s = session(d);
        }
        if (!now.isBefore(s.expiresAt())) { cache.invalidate(hash); return Optional.empty(); }
        if (!now.isBefore(s.seenAt().plus(SEEN_EVERY))) {
            Instant expires = expiry(s.createdAt(), now);
            Session seen = s;
            // Only bookkeeping: a failed update leaves the session working and is tried again on the next lookup.
            try {
                store(() -> sessions.updateOne(Filters.eq("_id", hash),
                        Updates.combine(Updates.set("seenAt", Date.from(now)), Updates.set("expiresAt", Date.from(expires)))));
                s = new Session(seen.hash(), seen.userId(), seen.name(), seen.avatar(), seen.guilds(), seen.createdAt(), now, expires, seen.authAt());
            } catch (StoreUnavailable ignored) {
                // kept as it was
            }
        }
        // A logout that ran while this lookup was reading wins.
        if (revoked.getIfPresent(hash) != null) return Optional.empty();
        cache.put(hash, s);
        return Optional.of(s);
    }

    /** Logs out one session. */
    public boolean delete(String token) {
        if (!wellFormed(token)) return false;
        String hash = hash(token);
        revoked.put(hash, Boolean.TRUE);
        cache.invalidate(hash);
        return store(() -> sessions.deleteOne(Filters.eq("_id", hash))).getDeletedCount() > 0;
    }

    /** Logs out every session of the user. */
    public long deleteAll(String userId) {
        cache.asMap().values().removeIf(s -> {
            if (!s.userId().equals(userId)) return false;
            revoked.put(s.hash(), Boolean.TRUE);
            return true;
        });
        store(() -> sessions.find(Filters.eq("userId", userId)).projection(Projections.include("_id")).into(new ArrayList<>()))
                .forEach(d -> revoked.put(d.getString("_id"), Boolean.TRUE));
        cache.asMap().values().removeIf(s -> s.userId().equals(userId));
        return store(() -> sessions.deleteMany(Filters.eq("userId", userId))).getDeletedCount();
    }

    /** One login, as its owner sees it: no id, token or hash, and no device (none is stored). */
    public record Login(Instant loggedInAt, Instant lastSeen, boolean current) {}

    public static final int LOGINS_SHOWN = 20;

    /** The user's logins that still work, newest first, at most {@link #LOGINS_SHOWN}; the caller's own is always among them. */
    public List<Login> logins(String userId, String currentHash) {
        var mine = Filters.and(Filters.eq("userId", userId), Filters.gt("expiresAt", Date.from(clock.instant())));
        var fields = Projections.include("createdAt", "seenAt", "authAt");
        return store(() -> {
            List<Document> rows = sessions.find(mine).projection(fields).sort(com.mongodb.client.model.Sorts.descending("createdAt"))
                    .limit(LOGINS_SHOWN).into(new ArrayList<>());
            if (rows.stream().noneMatch(d -> d.getString("_id").equals(currentHash))) {
                Document own = sessions.find(Filters.and(mine, Filters.eq("_id", currentHash))).projection(fields).first();
                if (own != null) {
                    if (rows.size() == LOGINS_SHOWN) rows.removeLast();
                    rows.add(own);
                }
            }
            return rows.stream().map(d -> {
                Date at = d.getDate("authAt") == null ? d.getDate("createdAt") : d.getDate("authAt");
                return new Login(at.toInstant(), d.getDate("seenAt").toInstant(), d.getString("_id").equals(currentHash));
            }).sorted(Comparator.comparing(Login::loggedInAt).reversed()).toList();
        });
    }

    /** How many sessions the user has (the data page, section 12.2). */
    public long count(String userId) { return store(() -> sessions.countDocuments(Filters.eq("userId", userId))); }

    /** One MongoDB call under the short timeout; a failure makes the next 5 s fail at once. */
    private <T> T store(java.util.function.Supplier<T> call) {
        if (clock.instant().isBefore(failingUntil)) throw new StoreUnavailable(null);
        try {
            return call.get();
        } catch (MongoException e) {
            failingUntil = clock.instant().plus(FAIL_FAST_FOR);
            throw new StoreUnavailable(e);
        }
    }

    private static Session session(Document d) {
        List<GuildRef> guilds = new ArrayList<>();
        for (Document g : d.getList("guilds", Document.class, List.of()))
            guilds.add(new GuildRef(g.getString("id"), Objects.toString(g.getString("name"), ""), Optional.ofNullable(g.getString("icon")),
                    g.getBoolean("owner", false), Permission.of(g.getString("permission"), g.getBoolean("owner", false))));
        Instant created = d.getDate("createdAt").toInstant();
        Date auth = d.getDate("authAt");
        return new Session(d.getString("_id"), d.getString("userId"), Objects.toString(d.getString("name"), ""),
                Optional.ofNullable(d.getString("avatar")), guilds, created, d.getDate("seenAt").toInstant(),
                d.getDate("expiresAt").toInstant(), auth == null ? created : auth.toInstant());
    }
}
