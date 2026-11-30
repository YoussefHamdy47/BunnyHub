package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Section 13: the one test that opens a socket. Like the two FreebieHttpTest loopback cases it fails inside this
 * machine's sandbox; it runs in CI or on a normal machine.
 */
class WebServerSmokeIT {
    @Test void servesHealthAndHomeOverARealSocket() throws Exception {
        int port;
        try (var probe = new ServerSocket(0)) { port = probe.getLocalPort(); }
        var config = new WebConfig(true, port, URI.create("http://127.0.0.1:" + port), false, false);
        var clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
        Assets assets = Assets.load();
        Layout layout = new Layout(config, assets);
        var parts = new WebSite.Parts(config, assets, layout, new FakeSiteData(clock), new PageCache(), List.of(), (k, s) -> {}, () -> true);
        var pipeline = new Pipeline(config, WebSite.routes(parts), new RateLimiter(clock), new ClientIp(false, List.of()),
                new SiteErrors(layout), o -> {}, Pipeline.MAX_IN_FLIGHT, Pipeline.PAGE_BUDGET, clock);
        WebServer server = WebServer.start(port, pipeline);
        try {
            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var health = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/healthz")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, health.statusCode());
            assertEquals("ok", health.body());
            var home = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).header("Accept-Encoding", "gzip").build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, home.statusCode());
            assertEquals("gzip", home.headers().firstValue("Content-Encoding").orElse(""));
            assertEquals("DENY", home.headers().firstValue("X-Frame-Options").orElse(""));
            var head = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, head.statusCode());
            assertEquals(0, head.body().length);
        } finally {
            server.stop();
            pipeline.close();
        }
    }
}
