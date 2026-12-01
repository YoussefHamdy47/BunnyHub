package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.details.GameDetailsSystem;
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

    private BotApi(ApiServer server, Pipeline pipeline, ScheduledExecutorService scheduler, GameDetailsSystem details) {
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
        RateLimiter limiter = new RateLimiter(clock);
        DiscordView discord = DiscordView.of(client, limiter, clock);
        ApiMetrics metrics = new ApiMetrics(clock);
        var db = client.getMongoManager().getDatabase();
        GameDetailsSystem details = GameDetailsSystem.start(db, DETAILS_AGENT, clock);
        Router router = routes(new LivePublicData(discord, Optional.of(details), clock), CommandList.from(client.getCommandRegistry()),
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
        new AccountRoutes(logins, sessions, discord, new GuildAccess(discord, clock),
                userId -> org.bunnys.bunnynexus.freebies.FreebieSystem.current()
                        .map(f -> org.bunnys.bunnynexus.settings.DmSettings.status(f.dms(), userId))).register(router);

        Pipeline pipeline = new Pipeline(router, new Signatures(config.keys(), clock), limiter, metrics, Pipeline.MAX_IN_FLIGHT,
                Pipeline.READ_BUDGET, config.accessLog(), clock, sessions::find, new ApiNonces(nonceDocs, clock));
        ApiServer server;
        try {
            server = ApiServer.start(config.bindAddress(), config.port(), pipeline);
        } catch (IOException | RuntimeException failure) {
            pipeline.close();
            details.stop();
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

        String keys = config.keys().keySet().stream().map(String::valueOf).collect(Collectors.joining(", "));
        BunnyLog.success("[BotApi] Listening on " + server.address().getAddress().getHostAddress() + ":" + server.address().getPort()
                + " (key IDs " + keys + "; writes " + (config.writes() ? "on" : "off") + ").");
        return new BotApi(server, pipeline, scheduler, details);
    }

    public void stop() {
        server.stop();
        pipeline.close();
        scheduler.shutdownNow();
        details.stop();
    }
}
