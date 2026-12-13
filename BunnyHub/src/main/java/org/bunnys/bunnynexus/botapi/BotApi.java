package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.details.GameDetailsSystem;
import org.bunnys.bunnynexus.settings.LiveWebSettings;
import org.bunnys.bunnynexus.settings.PersonalSettings;
import org.bunnys.bunnynexus.settings.WebAudit;
import org.bunnys.handler.BunnyHub;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The Bot API (docs/WEBSITE_DESIGN.md section 5): builds it from its parts (config, signatures, limits, routes,
 * pipeline, server) and owns its lifecycle and the hourly {@code [BotApi]} line. Started by the {@code BotApiService}
 * only when {@code BOT_API_ENABLED=true}.
 */
public final class BotApi {
    static final Duration SUMMARY_EVERY = Duration.ofHours(1);

    private final ApiServer server;
    private final Pipeline pipeline;
    private final ScheduledExecutorService scheduler;

    private final GameDetailsSystem details;
    private final org.bunnys.bunnynexus.consolegames.ConsoleGamesSystem consoleGames;

    private final Runnable lastFlush;

    private BotApi(ApiServer server, Pipeline pipeline, ScheduledExecutorService scheduler, GameDetailsSystem details,
                   org.bunnys.bunnynexus.consolegames.ConsoleGamesSystem consoleGames, Runnable lastFlush) {
        this.consoleGames = consoleGames;
        this.lastFlush = lastFlush;
        this.server = server;
        this.pipeline = pipeline;
        this.scheduler = scheduler;
        this.details = details;
    }

    /** The user agent of the game-details calls to Steam. */
    static final String DETAILS_AGENT = "BunnyNexus-Details/1.0";

    /** Every route of phase 1: the public reads and {@code /health}. */
    static Router routes(PublicData data, List<CommandList.Entry> commands, Supplier<Health.Status> health) {
        Router router = new Router();
        new PublicReads(data, commands, health).register(router);
        return router;
    }

    static Pipeline pipeline(BotApiConfig config, Router router, ApiMetrics metrics, Clock clock) {
        return new Pipeline(router, new Signatures(config.keys(), clock), new RateLimiter(clock), metrics, Pipeline.MAX_IN_FLIGHT,
                Pipeline.READ_BUDGET, config.accessLog(), clock);
    }

    public static BotApi start(BotApiConfig config, BunnyHub client) throws IOException {
        Clock clock = Clock.systemUTC();
        RateLimiter limiter = RateLimiter.shared(); // Shared with the DM buttons, so Subscribe in Discord counts as a web save.
        DiscordView discord = DiscordView.of(client, limiter, clock);
        ApiMetrics metrics = new ApiMetrics(clock);
        var db = client.getMongoManager().getDatabase();
        GameDetailsSystem details = GameDetailsSystem.start(db, DETAILS_AGENT, clock);
        // Contract v9: console game pages, from the store reads the bot already makes.
        var consoleGames = org.bunnys.bunnynexus.consolegames.ConsoleGamesSystem.start(db, DETAILS_AGENT, clock);
        Router router = routes(new LivePublicData(discord, Optional.of(details), Optional.of(consoleGames), clock), CommandList.from(client.getCommandRegistry()),
                Health.of(client, discord, clock));

        // Phase 3: login, sessions and the read-only server pages (sections 7.1 to 7.3).
        var sessionDocs = db.getCollection(org.bunnys.bunnynexus.accounts.WebSessions.COLLECTION);
        org.bunnys.bunnynexus.accounts.WebSessions.ensureIndexes(sessionDocs);
        var sessions = new org.bunnys.bunnynexus.accounts.WebSessions(sessionDocs, clock);
        var nonceDocs = db.getCollection(ApiNonces.COLLECTION);
        ApiNonces.ensureIndexes(nonceDocs);
        Supplier<Optional<String>> clientId = () -> Optional.ofNullable(client.getJDA()).map(j -> j.getSelfUser().getApplicationId());
        var logins = new org.bunnys.bunnynexus.accounts.Logins(new org.bunnys.bunnynexus.accounts.DiscordOAuth(), sessions, clientId,
                config.clientSecret(), config.dashboardUrl());
        // Phase 3c: the writes (sections 4.1, 5.4, 7.5 and 7.6), page counts (6.4) and the data page (12.2).
        var auditDocs = db.getCollection(WebAudit.COLLECTION);
        WebAudit.ensureIndexes(auditDocs);
        // Writes act as the member the live access check found (audit finding 1); a miss asks Discord once more.
        var webSettings = LiveWebSettings.of(client::getJDA, (guildId, userId) -> {
            var found = discord.checkedMember(guildId, userId);
            if (found.isPresent()) return found;
            discord.member(guildId, userId);
            return discord.checkedMember(guildId, userId);
        }, WebAudit.mongo(auditDocs), clock);
        var personal = PersonalSettings.live(client::getJDA);
        var access = new GuildAccess(discord, clock);
        new AccountRoutes(logins, sessions, discord, access, personal::status, webSettings::recent).register(router);
        var statsDocs = db.getCollection(WebStats.COLLECTION);
        WebStats.ensureIndexes(statsDocs);
        WebStats stats = new WebStats();
        var userData = new org.bunnys.bunnynexus.accounts.UserData(db, sessions,
                withDms(org.bunnys.bunnynexus.timers.TimerMenus.local(client::getJDA), org.bunnys.bunnynexus.freebies.FreebieDmGate.PROCESS), clock);
        new WriteRoutes(webSettings, personal, userData, stats, discord, access, limiter, UserLane.of(client::executeForUser, client::executeLastForUser),
                sessions::find, clock).register(router);

        Pipeline pipeline = new Pipeline(router, new Signatures(config.keys(), clock), limiter, metrics, Pipeline.MAX_IN_FLIGHT,
                Pipeline.READ_BUDGET, config.accessLog(), clock, sessions::find, new ApiNonces(nonceDocs, clock), config::writes);
        ApiServer server;
        try {
            server = ApiServer.start(config.bindAddress(), config.port(), pipeline);
        } catch (IOException | RuntimeException failure) {
            pipeline.close();
            details.stop();
            consoleGames.stop();
            throw failure;
        }
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BotApiSummary").daemon().factory());
        long hour = SUMMARY_EVERY.toSeconds();
        scheduler.scheduleAtFixedRate(() -> {
            try {
                BunnyLog.report(metrics.drainLine());
            } catch (RuntimeException failure) {
                BunnyLog.warning("[BotApi] summary failed | " + FailureDiagnostics.describe(failure));
            }
        }, hour, hour, TimeUnit.SECONDS);
        WebStats.Sink statsSink = WebStats.mongo(statsDocs);
        long flush = WebStats.FLUSH_EVERY.toSeconds();
        scheduler.scheduleAtFixedRate(() -> flushStats(stats, statsSink), flush, flush, TimeUnit.SECONDS);

        String keys = config.keys().keySet().stream().map(String::valueOf).collect(Collectors.joining(", "));
        BunnyLog.success("[BotApi] Listening on " + server.address().getAddress().getHostAddress() + ":" + server.address().getPort()
                + " (key IDs " + keys + "; writes " + (config.writes() ? "on" : "off") + ").");
        return new BotApi(server, pipeline, scheduler, details, consoleGames, () -> flushStats(stats, statsSink));
    }

    /** A deletion also ends everything of the person's DMs that had not left yet, once the subscription is gone. */
    static org.bunnys.bunnynexus.accounts.UserData.Local withDms(org.bunnys.bunnynexus.accounts.UserData.Local other,
                                                                org.bunnys.bunnynexus.freebies.FreebieDmGate gate) {
        return new org.bunnys.bunnynexus.accounts.UserData.Local() {
            @Override public Runnable forget(String userId) {
                Runnable after = other.forget(userId);
                return () -> { gate.forget(userId, Duration.ZERO); after.run(); };
            }

            @Override public int leaving(String userId) { return gate.forget(userId, Duration.ofSeconds(4)); }
        };
    }

    /** Audit finding 3: how long shutdown waits for running changes. */
    static final Duration DRAIN_FOR = Duration.ofSeconds(10);

    public void stop() {
        // No new changes, and the running ones finish before the server and handler threads go away.
        int left = pipeline.drain(DRAIN_FOR);
        if (left > 0) BunnyLog.warning("[BotApi] Shutting down with " + left + " change(s) still running after " + DRAIN_FOR.toSeconds() + " s.");
        server.stop();
        pipeline.close();
        scheduler.shutdownNow();
        lastFlush.run();
        details.stop();
        consoleGames.stop();
    }

    private static void flushStats(WebStats stats, WebStats.Sink sink) {
        try {
            stats.flush(sink);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[BotApi] Page counts not written; kept for the next try | " + FailureDiagnostics.describe(failure));
        }
    }
}
