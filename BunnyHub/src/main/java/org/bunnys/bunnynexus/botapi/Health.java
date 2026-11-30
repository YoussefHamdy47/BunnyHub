package org.bunnys.bunnynexus.botapi;

import org.bson.Document;
import org.bunnys.handler.BunnyHub;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * {@code /health}: whether JDA is connected and MongoDB answers a ping (section 5.4). The answer is kept for 5 seconds
 * so a burst of checks costs one ping.
 */
final class Health implements Supplier<Health.Status> {
    static final Duration KEEP = Duration.ofSeconds(5);

    record Status(boolean discord, boolean mongo) {
        boolean healthy() { return discord && mongo; }
    }

    private final BooleanSupplier discord, mongo;
    private final Clock clock;
    private volatile Status last = new Status(false, false);
    private volatile Instant at = Instant.EPOCH;

    Health(BooleanSupplier discord, BooleanSupplier mongo, Clock clock) { this.discord = discord; this.mongo = mongo; this.clock = clock; }

    static Health of(BunnyHub client, DiscordView discord, Clock clock) {
        return new Health(discord::connected, () -> {
            var manager = client.getMongoManager();
            if (manager == null || !manager.isConnected()) return false;
            Document reply = manager.getDatabase().runCommand(new Document("ping", 1));
            return reply.get("ok") instanceof Number n && n.doubleValue() == 1.0;
        }, clock);
    }

    @Override public Status get() {
        Instant now = clock.instant();
        if (at.plus(KEEP).isAfter(now)) return last;
        Status fresh = new Status(check(discord), check(mongo));
        last = fresh;
        at = now;
        return fresh;
    }

    private static boolean check(BooleanSupplier part) {
        try {
            return part.getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
