package org.bunnys.bunnynexus.nintendo;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieDmNews;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.health.SourceHealth;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.cards.Card;
import org.bunnys.handler.database.DB;
import org.bunnys.handler.utils.TokenLoader;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Starts {@link SwitchNews} on one daemon thread, checking Nintendo Life every {@link #EVERY}. Off unless
 * {@code NINTENDO_LIFE_ENABLED=true}: the owner turns it on after reading Nintendo Life's terms. Needs free-game
 * alerts running (the review channel and owners come from there) and respects their kill switch.
 */
public final class SwitchNewsSystem {
    public static final String ENABLED_KEY = "NINTENDO_LIFE_ENABLED";
    static final Duration FIRST = Duration.ofMinutes(3), EVERY = Duration.ofMinutes(15);
    static final String AGENT = "BunnyNexus-SwitchNews/1.0 (Discord bot)", HEALTH_ID = "nintendo_life";
    /** A news DM whose content is a Switch news item. */
    public static final String DM_KIND = "switch";
    private static final Permission[] POST = {Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS};
    private static volatile SwitchNewsSystem instance;

    private final ScheduledExecutorService executor;
    private final NintendoLifeFeed feed;
    private final SwitchNewsStore store;
    private final SwitchNews news;
    private final Clock clock;

    /** On only when the setting says exactly true; anything else, or nothing, is off. */
    public static boolean enabled(Function<String, String> env) {
        return "true".equalsIgnoreCase(String.valueOf(env.apply(ENABLED_KEY)).strip());
    }

    public static List<SourceHealth.Source> sources() {
        return List.of(new SourceHealth.Source(HEALTH_ID, "Switch news (Nintendo Life)", SourceHealth.CONSOLE));
    }

    private SwitchNewsSystem(SwitchNewsStore store, FreebieSubscriptions subscriptions, Supplier<JDA> jda, Clock clock) {
        this.store = store;
        this.clock = clock;
        feed = NintendoLifeFeed.create(AGENT);
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BunnySwitchNews").daemon().factory());
        var health = new SourceHealth(sources(), new SourceHealth.Mongo(DB.getDatabase()), SourceHealth.discord(jda, org.bunnys.Deployment.testInstance()));
        news = new SwitchNews(new SwitchNews.Feed() {
            @Override public Optional<List<NintendoLifeFeed.Tip>> read() throws java.io.IOException { return feed.read(); }
            @Override public void commit() { feed.commit(); }
            @Override public void rollback() { feed.rollback(); }
        }, store, card -> FreebieSystem.current().map(s -> s.postReview(FreebieStore.SWITCH_NEWS, card)).orElse(false),
                new DiscordPosts(jda), SwitchNewsSystem::planDms, subscriptions::forStore,
                () -> FreebieSystem.current().map(s -> s.repository().sendingPaused()).orElse(true),
                new SwitchNews.Health() {
                    @Override public void success(Instant now) { health.success(HEALTH_ID, now, now); }
                    @Override public void failure(String problem, Instant now) { health.failure(HEALTH_ID, problem, now); }
                });
        executor.scheduleWithFixedDelay(() -> {
            try {
                news.run(clock.instant());
                health.check(clock.instant());
            } catch (RuntimeException failure) {
                BunnyLog.warning("[Switch news] Check failed | " + FailureDiagnostics.describe(failure));
            }
        }, FIRST.toSeconds(), EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    /** Approved Switch news goes to everyone following Switch in DMs, counted like a game. */
    static void planDms(SwitchNewsStore.Item item, Instant now) {
        try {
            FreebieDmNews.plan(new FreebieDmNews.News(FreebieDmNews.switchId(item.id()), Optional.empty(), FreebieSection.SWITCH, true,
                    item.expiresAt(), DM_KIND, item.id()), now);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Switch news] DMs not queued | " + FailureDiagnostics.describe(failure));
        }
    }

    public static synchronized void start(BunnyHub client) {
        if (instance != null) return;
        if (!enabled(TokenLoader::getEnvQuietly)) {
            BunnyLog.info("[Switch news] Off (" + ENABLED_KEY + " is not true).");
            return;
        }
        if (client.getMongoManager() == null || !client.getMongoManager().isConnected()) { BunnyLog.warning("[Switch news] Off: no database."); return; }
        try {
            var store = new SwitchNewsStore(DB.getDatabase());
            store.installIndexes();
            instance = new SwitchNewsSystem(store, new FreebieSubscriptions(DB.getDatabase()), client::getJDA, Clock.systemUTC());
            BunnyLog.success("[Switch news] Started. Nintendo Life checked every " + EVERY.toMinutes() + " min; everything waits for review.");
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Switch news] Not started | " + FailureDiagnostics.describe(failure));
        }
    }

    public static synchronized void shutdown() {
        var system = instance;
        instance = null;
        if (system == null) return;
        system.executor.shutdownNow();
        system.feed.close();
    }

    public static boolean running() { return instance != null; }

    /** The card of a Switch news DM: our text only; empty once the item is gone, undone or over. */
    public static Optional<Card> dmCard(String kind, String ref) {
        var system = instance;
        if (system == null || !DM_KIND.equals(kind) || ref == null) return Optional.empty();
        return system.store.find(ref).filter(i -> i.state() == SwitchNewsStore.State.APPROVED && i.live(system.clock.instant()))
                .map(i -> SwitchNewsCards.post(i, Optional.empty()));
    }

    /** Approved items still offered, newest first, for the Console page; empty while off. */
    public static List<SwitchNewsStore.Item> current(Instant now) {
        var system = instance;
        return system == null ? List.of() : system.store.current(now);
    }

    // ---- owner actions (buttons, modal, /freebie-admin) -------------------------------------------------------------

    public record Result(boolean done, String text, Optional<Card> card) {}

    private static Optional<SwitchNewsSystem> live() { return Optional.ofNullable(instance); }

    public static String off() { return "Switch news is off (" + ENABLED_KEY + " is not true)."; }

    public static Optional<net.dv8tion.jda.api.modals.Modal> approveForm(String itemId) {
        return live().flatMap(s -> s.store.find(itemId)).filter(i -> i.state() == SwitchNewsStore.State.REVIEW).map(SwitchNewsCards::approveForm);
    }

    public static Result approve(String actorId, String itemId, String title, String label, String until) {
        var system = instance;
        if (system == null) return new Result(false, off(), Optional.empty());
        var outcome = system.news.approve(actorId, itemId, title, label, until, system.clock.instant());
        if (outcome.done()) system.executor.execute(() -> system.news.deliver(system.clock.instant()));
        return new Result(outcome.done(), outcome.text(), outcome.item().map(i -> SwitchNewsCards.decided(i, "Approved", actorId)));
    }

    public static Result reject(String actorId, String itemId) {
        var system = instance;
        if (system == null) return new Result(false, off(), Optional.empty());
        var outcome = system.news.reject(actorId, itemId, system.clock.instant());
        return new Result(outcome.done(), outcome.text(), outcome.item().map(i -> SwitchNewsCards.decided(i, "Rejected", actorId)));
    }

    public static Result undo(String actorId, String itemId) {
        var system = instance;
        if (system == null) return new Result(false, off(), Optional.empty());
        // Deleting server posts waits on Discord: on the Switch news thread, never the caller's.
        try {
            var outcome = system.executor.submit(() -> system.news.undo(actorId, itemId, system.clock.instant())).get(60, TimeUnit.SECONDS);
            return new Result(outcome.done(), outcome.text(), outcome.item().map(i -> SwitchNewsCards.decided(i, outcome.text(), actorId)));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Result(false, "Interrupted; try again.", Optional.empty());
        } catch (ExecutionException | TimeoutException failure) {
            return new Result(false, "Undo failed: " + FailureDiagnostics.describe(failure), Optional.empty());
        }
    }

    /** /freebie-admin switch-auto: on only under the auto-on rule. */
    public static String setAuto(String typeId, boolean on) {
        var system = instance;
        if (system == null) return off();
        var type = SwitchNewsRules.Type.byId(typeId);
        return type.map(t -> system.news.setAuto(t, on)).orElse("Unknown type.");
    }

    /** One line per type: decisions, unchanged rate, automatic posting. */
    public static String summary() {
        var system = instance;
        if (system == null) return off();
        var out = new StringBuilder();
        for (var type : SwitchNewsRules.Type.values()) {
            var s = system.store.stats(type);
            out.append(String.format(java.util.Locale.ROOT, "- **%s** (`%s`): %d approved (%d unchanged), %d rejected, %d expired · automatic %s%n",
                    type.name, type.id, s.approved(), s.approvedUnchanged(), s.rejected(), s.expired(),
                    s.autoOn() ? "on" : SwitchNews.autoRefusal(type, s).map(r -> "off (" + r + ")").orElse("off (allowed)")));
        }
        return out.toString().strip();
    }

    private record DiscordPosts(Supplier<JDA> jda) implements SwitchNews.Discord {
        @Override public boolean ready() {
            JDA current = jda.get();
            return current != null && current.getStatus() == JDA.Status.CONNECTED;
        }

        @Override public SwitchNews.Result send(String guildId, String channelId, MessageCreateData message) {
            var guild = jda.get().getGuildById(guildId);
            if (guild == null) return SwitchNews.Result.failed("not in the server");
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, channelId);
            if (channel == null) return SwitchNews.Result.failed("channel deleted");
            if (!guild.getSelfMember().hasPermission(channel, POST)) return SwitchNews.Result.failed("no permission to post");
            try {
                return SwitchNews.Result.sent(channel.sendMessage(message).submit().get(30, TimeUnit.SECONDS).getId());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return SwitchNews.Result.failed("interrupted");
            } catch (ExecutionException | TimeoutException | RuntimeException failure) {
                return SwitchNews.Result.failed(FailureDiagnostics.describe(failure));
            }
        }

        @Override public void delete(String guildId, String channelId, String messageId) {
            var guild = jda.get() == null ? null : jda.get().getGuildById(guildId);
            var channel = guild == null ? null : guild.getChannelById(StandardGuildMessageChannel.class, channelId);
            if (channel == null) return;
            try { channel.deleteMessageById(messageId).submit().get(30, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            catch (ExecutionException | TimeoutException | RuntimeException failure) {
                BunnyLog.warning("[Switch news] Undo: post in " + guildId + " not deleted | " + FailureDiagnostics.describe(failure));
            }
        }
    }
}
