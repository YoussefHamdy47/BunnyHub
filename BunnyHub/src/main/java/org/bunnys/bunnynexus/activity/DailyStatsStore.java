package org.bunnys.bunnynexus.activity;

import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.bson.Document;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/** One small record per application. A lease coordinates overlapping deploys; only successful sends count. */
public final class DailyStatsStore {
    static final Duration LEASE = Duration.ofMinutes(10);
    private final MongoCollection<Document> records;

    public DailyStatsStore(MongoDatabase database) { records = database.getCollection("BotActivityStats"); }

    public record Claim(String applicationId, String day, String token) {}

    public boolean alreadySent(String applicationId, LocalDate day) {
        return records.find(and(eq("_id", applicationId), eq("sentDay", day.toString()))).first() != null;
    }

    public Optional<Claim> claim(String applicationId, LocalDate day, Instant now) {
        var claim = new Claim(applicationId, day.toString(), UUID.randomUUID().toString());
        try {
            var doc = records.findOneAndUpdate(and(eq("_id", applicationId), ne("sentDay", claim.day()),
                            or(exists("leaseUntil", false), lte("leaseUntil", Date.from(now)))),
                    combine(set("leaseToken", claim.token()), set("leaseUntil", Date.from(now.plus(LEASE)))),
                    new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
            return doc == null ? Optional.empty() : Optional.of(claim);
        } catch (MongoException collision) {
            // The application record exists, but today was sent or another worker still owns its lease.
            if (collision.getCode() == 11000) return Optional.empty();
            throw collision;
        }
    }

    public void sent(Claim claim, String messageId, Instant now) {
        records.updateOne(and(eq("_id", claim.applicationId()), eq("leaseToken", claim.token())),
                combine(set("sentDay", claim.day()), set("messageId", messageId), set("sentAt", Date.from(now)),
                        unset("leaseToken"), unset("leaseUntil")));
    }

    public void release(Claim claim) {
        records.updateOne(and(eq("_id", claim.applicationId()), eq("leaseToken", claim.token())),
                combine(unset("leaseToken"), unset("leaseUntil")));
    }
}
