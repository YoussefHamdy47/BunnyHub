package org.bunnys.bunnynexus.web;

import net.dv8tion.jda.api.JDA;
import org.bson.Document;
import org.bunnys.handler.BunnyHub;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.BooleanSupplier;

/**
 * {@code /healthz}: true when JDA is connected and MongoDB answers a ping (section 5.1). The answer is kept for
 * 5 seconds so a burst of checks from many addresses costs one ping; the per-IP bucket covers the rest.
 */
final class Health implements BooleanSupplier {
    static final Duration KEEP = Duration.ofSeconds(5);

    private final BooleanSupplier discord, mongo;
    private final Clock clock;
    private volatile boolean last;
    private volatile Instant at = Instant.EPOCH;

    Health(BooleanSupplier discord, BooleanSupplier mongo, Clock clock) { this.discord = discord; this.mongo = mongo; this.clock = clock; }

    static Health of(BunnyHub client, Clock clock) {
        return new Health(() -> {
            JDA jda = client.getJDA();
            return jda != null && jda.getStatus() == JDA.Status.CONNECTED;
        }, () -> {
            var manager = client.getMongoManager();
            if (manager == null || !manager.isConnected()) return false;
            Document reply = manager.getDatabase().runCommand(new Document("ping", 1));
            return reply.get("ok") instanceof Number n && n.doubleValue() == 1.0;
        }, clock);
    }

    @Override public boolean getAsBoolean() {
        Instant now = clock.instant();
        if (at.plus(KEEP).isAfter(now)) return last;
        boolean healthy;
        try {
            healthy = discord.getAsBoolean() && mongo.getAsBoolean();
        } catch (RuntimeException e) {
            healthy = false;
        }
        last = healthy;
        at = now;
        return healthy;
    }
}
