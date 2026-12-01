package org.bunnys.bunnynexus.accounts;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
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
 */
public class WebSessions {
    public static final String COLLECTION = "WebSessions";
    public static final Duration ABSOLUTE = Duration.ofDays(7), IDLE = Duration.ofDays(3), SEEN_EVERY = Duration.ofMinutes(10);
    public static final Duration CACHE_FOR = Duration.ofSeconds(30);
    public static final int CACHE_SIZE = 1_000;
    /** Section 7.2: a token that isn't 43 base64url characters is refused before any lookup. */
    public static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** A server from the login, for display only (section 7.3 checks access live). */
    public record GuildRef(String id, String name, Optional<String> icon, boolean owner) {}

    public record Session(String hash, String userId, String name, Optional<String> avatar, List<GuildRef> guilds,
                          Instant createdAt, Instant seenAt, Instant expiresAt) {
        public Session { guilds = List.copyOf(guilds); }
        @Override public String toString() { return "Session[user=" + userId + "]"; }
    }

    public record Created(String token, Session session) {
        @Override public String toString() { return "Created[" + session + "]"; }
    }

    private final MongoCollection<Document> sessions;
    private final Clock clock;
    private final Cache<String, Session> cache;

    public WebSessions(MongoCollection<Document> sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
        this.cache = Caffeine.newBuilder().maximumSize(CACHE_SIZE).expireAfterWrite(CACHE_FOR.toNanos(), TimeUnit.NANOSECONDS)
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
        Session s = new Session(hash(token), userId, name, avatar, guilds, now, now, expiry(now, now));
        List<Document> list = new ArrayList<>();
        for (GuildRef g : s.guilds())
            list.add(new Document("id", g.id()).append("name", g.name()).append("icon", g.icon().orElse(null)).append("owner", g.owner()));
        sessions.insertOne(new Document("_id", s.hash()).append("userId", userId).append("name", name).append("avatar", avatar.orElse(null))
                .append("guilds", list).append("createdAt", Date.from(now)).append("seenAt", Date.from(now))
                .append("expiresAt", Date.from(s.expiresAt())));
        return new Created(token, s);
    }

    /** The live session for {@code token}; empty for a malformed, unknown, expired or logged-out token. */
    public Optional<Session> find(String token) {
        if (!wellFormed(token)) return Optional.empty();
        String hash = hash(token);
        Instant now = clock.instant();
        Session s = cache.getIfPresent(hash);
        if (s == null) {
            Document d = sessions.find(Filters.eq("_id", hash)).first();
            if (d == null) return Optional.empty();
            s = session(d);
        }
        if (!now.isBefore(s.expiresAt())) { cache.invalidate(hash); return Optional.empty(); }
        if (!now.isBefore(s.seenAt().plus(SEEN_EVERY))) {
            Instant expires = expiry(s.createdAt(), now);
            sessions.updateOne(Filters.eq("_id", hash), Updates.combine(Updates.set("seenAt", Date.from(now)), Updates.set("expiresAt", Date.from(expires))));
            s = new Session(s.hash(), s.userId(), s.name(), s.avatar(), s.guilds(), s.createdAt(), now, expires);
        }
        cache.put(hash, s);
        return Optional.of(s);
    }

    /** Logs out one session. */
    public boolean delete(String token) {
        if (!wellFormed(token)) return false;
        String hash = hash(token);
        cache.invalidate(hash);
        return sessions.deleteOne(Filters.eq("_id", hash)).getDeletedCount() > 0;
    }

    /** Logs out every session of the user. */
    public long deleteAll(String userId) {
        cache.asMap().values().removeIf(s -> s.userId().equals(userId));
        return sessions.deleteMany(Filters.eq("userId", userId)).getDeletedCount();
    }

    /** How many sessions the user has (the data page, section 12.2). */
    public long count(String userId) { return sessions.countDocuments(Filters.eq("userId", userId)); }

    private static Session session(Document d) {
        List<GuildRef> guilds = new ArrayList<>();
        for (Document g : d.getList("guilds", Document.class, List.of()))
            guilds.add(new GuildRef(g.getString("id"), Objects.toString(g.getString("name"), ""), Optional.ofNullable(g.getString("icon")),
                    g.getBoolean("owner", false)));
        return new Session(d.getString("_id"), d.getString("userId"), Objects.toString(d.getString("name"), ""),
                Optional.ofNullable(d.getString("avatar")), guilds, d.getDate("createdAt").toInstant(), d.getDate("seenAt").toInstant(),
                d.getDate("expiresAt").toInstant());
    }
}
