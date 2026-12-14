package org.bunnys.services;

import org.bunnys.bunnynexus.activity.BotActivity;
import org.bunnys.bunnynexus.activity.DailyStatsStore;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;
import org.bunnys.utils.BunnyLog;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Noon in Cairo, with same-day catch-up after downtime and persistent deduplication across restarts. */
@SuppressWarnings("unused") // Discovered reflectively by BunnyServices.
public final class DailyBotStats implements BunnyService {
    private ScheduledExecutorService executor;
    private LocalDate sentDay;

    @Override public String name() { return "daily bot stats"; }

    @Override public void start(BunnyHub client) {
        if (org.bunnys.Deployment.testInstance()) return;
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BotStats").daemon().factory());
        executor.scheduleWithFixedDelay(() -> {
            try { check(client, Clock.systemUTC()); }
            catch (RuntimeException failure) { BunnyLog.warning("[BotActivity] Daily stats not sent: " + failure.getClass().getSimpleName()); }
        }, 1, 5, TimeUnit.MINUTES);
        BunnyLog.info("[BotActivity] Daily stats scheduled for 12:00 Africa/Cairo in " + BotActivity.CHANNEL_ID + ".");
    }

    static boolean due(Instant now) { return now.atZone(BotActivity.ZONE).getHour() >= 12; }

    void check(BunnyHub client, Clock clock) {
        Instant now = clock.instant();
        LocalDate day = now.atZone(BotActivity.ZONE).toLocalDate();
        if (!due(now) || day.equals(sentDay)) return;
        var jda = client.getJDA();
        var mongo = client.getMongoManager();
        if (!BotActivity.enabled(jda) || !BotActivity.ready(jda) || mongo == null || !mongo.isConnected()) return;
        var channel = BotActivity.channel(jda);
        if (channel == null) return; // Nothing is claimed while the destination is missing or unwritable.
        var store = new DailyStatsStore(mongo.getDatabase());
        if (store.alreadySent(jda.getSelfUser().getId(), day)) { sentDay = day; return; }
        var claim = store.claim(jda.getSelfUser().getId(), day, now);
        if (claim.isEmpty()) return;
        boolean delivered = false;
        try {
            var card = BotActivity.daily(BotActivity.totals(jda), now, client.getStartTime(), jda.getGatewayPing(),
                    client.getCommandRegistry().getCommandCount(), client.getVersion());
            var sent = channel.sendMessage(card.message()).setAllowedMentions(List.of())
                    .submit().get(30, TimeUnit.SECONDS);
            delivered = true;
            sentDay = day;
            store.sent(claim.get(), sent.getId(), clock.instant());
            BunnyLog.info("[BotActivity] Daily stats posted for " + day + ".");
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            // After an acknowledged send, keep the lease if saving fails rather than immediately sending twice.
            if (!delivered) store.release(claim.get());
            BunnyLog.warning("[BotActivity] Daily stats delivery/save failed: " + failure.getClass().getSimpleName());
        }
    }

    @Override public void shutdown() { if (executor != null) executor.shutdownNow(); }
}
