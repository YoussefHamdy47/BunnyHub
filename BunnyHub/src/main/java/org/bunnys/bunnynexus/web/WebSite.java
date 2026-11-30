package org.bunnys.bunnynexus.web;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bunnys.handler.BunnyHub;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Builds the public website from its parts (config, data, routes, pipeline, server) and owns its lifecycle: the
 * server, the hourly {@code [Web]} summary and the {@code WebStats} writes. Started by the {@code Website} service
 * only when {@code WEB_ENABLED=true}.
 */
public final class WebSite {
    static final Duration SUMMARY_EVERY = Duration.ofHours(1);

    private final WebServer server;
    private final Pipeline pipeline;
    private final ScheduledExecutorService scheduler;
    private final Runnable finalFlush;

    private WebSite(WebServer server, Pipeline pipeline, ScheduledExecutorService scheduler, Runnable finalFlush) {
        this.server = server;
        this.pipeline = pipeline;
        this.scheduler = scheduler;
        this.finalFlush = finalFlush;
    }

    /** Everything the public host's routes read. */
    record Parts(WebConfig config, Assets assets, Layout layout, SiteData data, PageCache cache, List<CommandList.Entry> commands,
                 Pages.Clicks clicks, BooleanSupplier healthy) {}

    /** Health and static files. */
    static Router routes(Assets assets, BooleanSupplier healthy) {
        var router = new Router().param("asset", assets::exists);
        router.get("/healthz", Router.RouteClass.HEALTH, request -> healthy.getAsBoolean()
                ? WebResponse.text(200, "ok").caching(WebResponse.Caching.NO_STORE)
                : WebResponse.text(503, "unavailable").caching(WebResponse.Caching.NO_STORE));
        router.get("/assets/{asset}", Router.RouteClass.ASSET, request -> assets.serve(request.param("asset").orElseThrow()));
        router.get("/favicon.ico", Router.RouteClass.ASSET, request -> assets.favicon());
        return router;
    }

    /** Every route of the public host: health, assets, pages, redirects and the API. */
    static Router routes(Parts parts) {
        Router router = routes(parts.assets(), parts.healthy());
        new Pages(parts.config(), parts.layout(), parts.data(), parts.cache(), parts.commands(), parts.clicks()).register(router);
        new Api(parts.data(), parts.cache()).register(router);
        return router;
    }

    public static WebSite start(WebConfig config, BunnyHub client) throws IOException {
        Clock clock = Clock.systemUTC();
        Assets assets = Assets.load();
        Layout layout = new Layout(config, assets);
        WebMetrics metrics = new WebMetrics();
        WebStats stats = new WebStats(clock);
        var parts = new Parts(config, assets, layout, new LiveSiteData(client, clock), new PageCache(),
                CommandList.from(client.getCommandRegistry()), stats, Health.of(client, clock));
        Consumer<Pipeline.Outcome> observer = metrics.andThen(stats);
        Pipeline pipeline = new Pipeline(config, routes(parts), new RateLimiter(clock), new ClientIp(config.trustCloudflare(), cloudflareRanges()),
                new SiteErrors(layout), observer, Pipeline.MAX_IN_FLIGHT, Pipeline.PAGE_BUDGET, clock);
        WebServer server;
        try {
            server = WebServer.start(config.port(), pipeline);
        } catch (IOException | RuntimeException failure) {
            pipeline.close();
            throw failure;
        }

        MongoCollection<Document> collection = client.getMongoManager().getDatabase().getCollection(WebStats.COLLECTION);
        WebStats.Sink sink = WebStats.mongo(collection);
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BunnyWebStats").daemon().factory());
        scheduler.execute(guarded("indexes", () -> WebStats.ensureIndexes(collection)));
        long flush = WebStats.FLUSH_EVERY.toSeconds(), hour = SUMMARY_EVERY.toSeconds();
        scheduler.scheduleWithFixedDelay(guarded("stats", () -> stats.flush(sink)), flush, flush, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(guarded("summary", () -> BunnyLog.report(metrics.drainLine())), hour, hour, TimeUnit.SECONDS);

        BunnyLog.success("[Web] Serving " + config.publicUrl() + " on port " + server.port() + ".");
        return new WebSite(server, pipeline, scheduler, guarded("stats", () -> stats.flush(sink)));
    }

    public void stop() {
        server.stop();
        pipeline.close();
        scheduler.shutdownNow();
        finalFlush.run();
    }

    private static Runnable guarded(String what, Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (RuntimeException failure) {
                BunnyLog.warning("[Web] " + what + " failed | " + FailureDiagnostics.describe(failure));
            }
        };
    }

    static List<ClientIp.Cidr> cloudflareRanges() throws IOException {
        try (InputStream in = WebSite.class.getResourceAsStream("/web/cloudflare-ips.txt")) {
            if (in == null) throw new IOException("web/cloudflare-ips.txt is missing from the jar");
            return ClientIp.ranges(in);
        }
    }

    /** Plain error bodies for tests: the message and the request id only, never a stack trace (section 8.7). */
    static final Pipeline.Errors PLAIN_ERRORS = new Pipeline.Errors() {
        @Override public WebResponse page(int status, String message, String requestId) {
            return WebResponse.text(status, message + "\nRequest " + requestId);
        }
        @Override public WebResponse api(int status, String error, String requestId) {
            return WebResponse.json(status, ("{\"error\":\"" + error + "\"}").getBytes(StandardCharsets.UTF_8));
        }
        @Override public WebResponse limited(boolean api, long retryAfter) {
            return api ? WebResponse.json(429, Json.bytes(new Json.Limited("rate_limited", retryAfter)))
                    : WebResponse.text(429, "Too many requests.");
        }
    };
}
