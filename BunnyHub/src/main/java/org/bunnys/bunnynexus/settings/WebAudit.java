package org.bunnys.bunnynexus.settings;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import org.bson.Document;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.eq;

/**
 * Every successful settings change made on the website (docs/WEBSITE_DESIGN.md sections 6.4 and 7.6): who, what and
 * when, shown as a server's last 10 changes. No IP address, no token, nothing from the request but the user's Discord
 * id and name (the name so the page can say "@name" without asking Discord). Kept 180 days (TTL on {@code at}).
 */
public final class WebAudit {
    public static final String COLLECTION = "WebAudit";
    public static final Duration KEEP = Duration.ofDays(180);
    /** Section 5.4: the server page shows the last 10 changes. */
    public static final int SHOWN = 10;
    /** A summary is a short line; anything longer is cut. */
    static final int MAX_SUMMARY = 300;

    /** One change. {@code action} is a stable code such as {@code free-games.save}; {@code summary} is plain text. */
    public record Change(Instant at, String userId, String name, String action, String summary) {}

    /** Where changes go; MongoDB in the bot, a list in tests. */
    public interface Log {
        void record(String guildId, Change change);
        /** The newest {@link #SHOWN} changes, newest first. */
        List<Change> recent(String guildId);
    }

    private WebAudit() {}

    public static void ensureIndexes(MongoCollection<Document> audit) {
        audit.createIndex(Indexes.compoundIndex(Indexes.ascending("guildId"), Indexes.descending("at")), new IndexOptions().name("guild_at"));
        audit.createIndex(Indexes.ascending("at"), new IndexOptions().name("ttl_at").expireAfter(KEEP.toSeconds(), TimeUnit.SECONDS));
    }

    static String cut(String summary) {
        return summary.length() <= MAX_SUMMARY ? summary : summary.substring(0, MAX_SUMMARY - 1) + "…";
    }

    public static Log mongo(MongoCollection<Document> audit) {
        return new Log() {
            @Override public void record(String guildId, Change c) {
                audit.insertOne(new Document("guildId", guildId).append("userId", c.userId()).append("name", c.name())
                        .append("action", c.action()).append("summary", cut(c.summary())).append("at", Date.from(c.at())));
            }

            @Override public List<Change> recent(String guildId) {
                List<Change> out = new ArrayList<>();
                for (Document d : audit.find(eq("guildId", guildId)).sort(Sorts.descending("at")).limit(SHOWN))
                    out.add(new Change(d.getDate("at").toInstant(), d.getString("userId"), d.getString("name"), d.getString("action"), d.getString("summary")));
                return out;
            }
        };
    }
}
