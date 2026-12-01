package org.bunnys.bunnynexus.botapi;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import org.bson.Document;

import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/**
 * Write replay protection (docs/WEBSITE_DESIGN.md section 5.2, rule 7): every {@code PUT}, {@code POST} and
 * {@code DELETE} stores its nonce here before it runs. {@code _id} is the nonce, so a second insert fails with a
 * duplicate key: a replay, refused with a bare 401, across restarts and across bot processes. Kept 2 minutes (TTL),
 * longer than the 30 s signing window plus the TTL monitor's lag.
 */
final class ApiNonces implements Pipeline.WriteNonces {
    static final String COLLECTION = "ApiNonces";
    static final Duration KEEP = Duration.ofMinutes(2);

    private final MongoCollection<Document> nonces;
    private final Clock clock;

    ApiNonces(MongoCollection<Document> nonces, Clock clock) { this.nonces = nonces; this.clock = clock; }

    static void ensureIndexes(MongoCollection<Document> nonces) {
        nonces.createIndex(Indexes.ascending("at"), new IndexOptions().name("ttl_at").expireAfter(KEEP.toSeconds(), TimeUnit.SECONDS));
    }

    @Override public boolean claim(String nonce) {
        try {
            nonces.insertOne(new Document("_id", nonce).append("at", Date.from(clock.instant())));
            return true;
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false;
            throw e;
        }
    }
}
