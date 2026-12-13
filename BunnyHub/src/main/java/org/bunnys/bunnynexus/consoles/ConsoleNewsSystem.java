package org.bunnys.bunnynexus.consoles;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.database.DB;
import org.bunnys.handler.utils.TokenLoader;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * PS Plus, Game Pass, Free Play Days and in-game item news for the Console section (see {@link ConsoleNews}): checked every {@link #EVERY} on one
 * daemon thread. CONSOLE_NEWS_ENABLED=false turns it off. Respects the free-games kill switch.
 */
public final class ConsoleNewsSystem {
    static final Duration FIRST = Duration.ofMinutes(2), EVERY = Duration.ofHours(3);
    static final String AGENT = "BunnyNexus-Console/1.0 (Discord bot)";
    private static final Permission[] POST = {Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS};
    /**
     * What existing Console channels get turned on for, once: PlayStation channels get PS Plus, Xbox channels Game Pass
     * and Free Play Days. In-game items stay off until a server ticks them.
     */
    static final Map<FreebieStore, FreebieStore> TURN_ON = Map.of(FreebieStore.PLAYSTATION, FreebieStore.PS_PLUS,
            FreebieStore.XBOX, FreebieStore.GAME_PASS);
    private static volatile ConsoleNewsSystem instance;

    private final ScheduledExecutorService executor;
    private final ConsoleFeeds feeds;
    private final ConsoleNews news;
    private final ConsoleNewsStore store;
    private final Clock clock;
    private final org.bunnys.bunnynexus.health.SourceHealth health;

    private ConsoleNewsSystem(ConsoleNewsStore store, FreebieSubscriptions subscriptions, Supplier<JDA> jda, Clock clock) {
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BunnyConsoleNews").daemon().factory());
        feeds = new ConsoleFeeds(AGENT);
        this.clock = clock;
        this.store = store;
        var news = new ConsoleNews(feeds, store, new DiscordPosts(jda), subscriptions::forStore,
                () -> FreebieSystem.current().map(s -> s.repository().sendingPaused()).orElse(false));
        health = new org.bunnys.bunnynexus.health.SourceHealth(ConsoleNews.sources(), new org.bunnys.bunnynexus.health.SourceHealth.Mongo(DB.getDatabase()),
                org.bunnys.bunnynexus.health.SourceHealth.discord(jda, org.bunnys.Deployment.testInstance()));
        news.withHealth(health);
        // Extra alerts in DMs: queued with the post, sent by the free-game DM queue (which keeps its own rules).
        news.withDms((extra, key, postId, until, now) -> {
            try {
                org.bunnys.bunnynexus.freebies.FreebieDmNews.plan(new org.bunnys.bunnynexus.freebies.FreebieDmNews.News(
                        org.bunnys.bunnynexus.freebies.FreebieDmNews.extraId(extra, key), Optional.of(extra), extra.section, false, until, CONSOLE_POST, postId), now);
            } catch (RuntimeException failure) {
                BunnyLog.warning("[Console] " + extra.label + " DMs not queued | " + FailureDiagnostics.describe(failure));
            }
        });
        org.bunnys.bunnynexus.freebies.FreebieDmNews.register(new DmContent(store));
        this.news = news;
        executor.scheduleWithFixedDelay(() -> {
            try {
                // A split that failed at startup (a database hiccup) is tried again here; once done this costs nothing.
                org.bunnys.bunnynexus.freebies.ConsoleSplit.ensure(DB.getDatabase());
                migrate(store, subscriptions, clock.instant());
                news.run(clock.instant());
            } catch (RuntimeException failure) {
                BunnyLog.warning("[Console] Check failed | " + FailureDiagnostics.describe(failure));
            }
        }, FIRST.toSeconds(), EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Once: every channel posting PlayStation (Xbox) free games also gets PS Plus (Game Pass) news, with the same
     * role. Servers can untick either in the dashboard.
     */
    static void migrate(ConsoleNewsStore store, FreebieSubscriptions subscriptions, Instant now) {
        var state = store.state();
        if (state.migrated()) return;
        int added = 0;
        for (var entry : TURN_ON.entrySet())
            for (var s : subscriptions.forStore(entry.getKey()))
                if (subscriptions.find(s.guildId(), s.channelId(), entry.getValue()).isEmpty()
                        && subscriptions.save(new FreebieSubscriptions.Subscription(s.guildId(), s.channelId(), entry.getValue(), s.roleId()),
                        "console-news", now) != FreebieSubscriptions.SaveResult.LIMIT_REACHED) added++;
        store.save(state.withMigrated());
        BunnyLog.success("[Console] Turned on PS Plus / Game Pass news for " + added + " existing console setting(s)");
    }

    public static synchronized void start(BunnyHub client) {
        if (instance != null) return;
        if ("false".equalsIgnoreCase(String.valueOf(TokenLoader.getEnvQuietly("CONSOLE_NEWS_ENABLED")).strip())) {
            BunnyLog.info("[Console] Off (CONSOLE_NEWS_ENABLED=false).");
            return;
        }
        if (client.getMongoManager() == null || !client.getMongoManager().isConnected()) { BunnyLog.warning("[Console] Off: no database."); return; }
        try {
            org.bunnys.bunnynexus.freebies.ConsoleSplit.atStartup(DB.getDatabase());
            var store = new ConsoleNewsStore(DB.getDatabase());
            store.installIndexes();
            instance = new ConsoleNewsSystem(store, new FreebieSubscriptions(DB.getDatabase()), client::getJDA, Clock.systemUTC());
            BunnyLog.success("[Console] Started. PS Plus, Game Pass, Free Play Days and in-game items checked every 3 h.");
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Console] Not started | " + FailureDiagnostics.describe(failure));
        }
    }

    /**
     * The free-games catch-up reached a channel (only when it is new to its section, or on the explicit "post current
     * games" button): its PS Plus and Game Pass settings also get the console news that is still current, once each.
     * Runs on the console news thread, never the caller's.
     */
    public static void catchUp(java.util.List<FreebieSubscriptions.Subscription> channel) {
        var system = instance;
        if (system == null) return;
        var wanted = channel.stream().filter(s -> s.store() == FreebieStore.PS_PLUS || s.store() == FreebieStore.PS_PLUS_CATALOG
                || s.store() == FreebieStore.GAME_PASS).toList();
        if (wanted.isEmpty()) return;
        system.executor.execute(() -> {
            try {
                int sent = system.news.catchUp(wanted, system.clock.instant());
                if (sent > 0) BunnyLog.success("[Console] Catch-up: " + sent + " current post(s) to " + wanted.getFirst().channelId());
            } catch (RuntimeException failure) {
                BunnyLog.warning("[Console] Catch-up failed | " + FailureDiagnostics.describe(failure));
            }
        });
    }

    /** The PS Plus and Game Pass games the Bot API lists, from the stored posts only; empty while console news is off. */
    public static Optional<ConsoleCurrent> current(Instant now) {
        var system = instance;
        return system == null ? Optional.empty() : Optional.of(ConsoleCurrent.of(system.store.recent(now.minus(ConsoleNews.KEEP)), now));
    }

    /** What the Console page shows (contract v8), from stored data only; empty while console news is off. */
    public static Optional<ConsolePage> page(Instant now) {
        var system = instance;
        if (system == null) return Optional.empty();
        return Optional.of(ConsolePage.of(system.store.recent(now.minus(ConsoleNews.KEEP)), system.store.page(), sources(system, now), now));
    }

    /** The console sources, then the PlayStation and Xbox deal stores (read from the same health store). */
    private static List<org.bunnys.bunnynexus.health.SourceHealth.Status> sources(ConsoleNewsSystem system, Instant now) {
        List<org.bunnys.bunnynexus.health.SourceHealth.Status> all = new ArrayList<>(system.health.statuses(now));
        try {
            all.addAll(org.bunnys.bunnynexus.health.SourceHealth.statuses(org.bunnys.bunnynexus.deals.DealSystem.consoleSources(),
                    new org.bunnys.bunnynexus.health.SourceHealth.Mongo(DB.getDatabase()), now));
        } catch (RuntimeException unreadable) { /* the console sources alone */ }
        return all;
    }

    public static synchronized void shutdown() {
        var system = instance;
        instance = null;
        if (system == null) return;
        system.executor.shutdownNow();
        system.feeds.close();
    }

    /** A news DM whose content is a console post. */
    static final String CONSOLE_POST = "console";

    /** News DM content: console posts by id, and anything else registered later (Switch news) by its own kind. */
    record DmContent(ConsoleNewsStore store) implements org.bunnys.bunnynexus.freebies.FreebieDmNews.Content {
        @Override public Optional<org.bunnys.handler.cards.Card> card(String kind, String ref) {
            if (CONSOLE_POST.equals(kind)) return store.find(ref).map(p -> p.card(Optional.empty()));
            return org.bunnys.bunnynexus.nintendo.SwitchNewsSystem.dmCard(kind, ref);
        }
    }

    private record DiscordPosts(Supplier<JDA> jda) implements ConsoleNews.Discord {
        @Override public boolean ready() {
            JDA current = jda.get();
            return current != null && current.getStatus() == JDA.Status.CONNECTED;
        }

        @Override public Optional<String> send(String guildId, String channelId, MessageCreateData message) {
            var guild = jda.get().getGuildById(guildId);
            if (guild == null) return Optional.of("not in the server");
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, channelId);
            if (channel == null) return Optional.of("channel deleted");
            if (!guild.getSelfMember().hasPermission(channel, POST)) return Optional.of("no permission to post");
            try {
                channel.sendMessage(message).submit().get(30, TimeUnit.SECONDS);
                return Optional.empty();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Optional.of("interrupted");
            } catch (ExecutionException | TimeoutException | RuntimeException failure) {
                return Optional.of(FailureDiagnostics.describe(failure));
            }
        }
    }
}
