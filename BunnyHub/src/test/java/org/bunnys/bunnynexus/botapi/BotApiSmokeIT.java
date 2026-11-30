package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The one test that opens a socket. Like the two FreebieHttpTest loopback cases it fails inside this machine's
 * sandbox; it runs in CI or on a normal machine.
 */
class BotApiSmokeIT {
    @Test void servesSignedRequestsOverARealSocket() throws Exception {
        Clock clock = Clock.systemUTC();
        var router = BotApi.routes(FakePublicData.standard(), List.of(), () -> new Health.Status(true, true));
        var pipeline = new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {}, Pipeline.MAX_IN_FLIGHT,
                Pipeline.READ_BUDGET, false, clock);
        ApiServer server = ApiServer.start(InetAddress.getLoopbackAddress(), 0, pipeline);
        try {
            int port = server.address().getPort();
            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var b = TestRequests.signed(clock).target("/internal/v1/public/free");
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + b.target));
            b.headers(b.signature()).forEach((name, values) -> { if (!name.equals("Host")) values.forEach(v -> request.header(name, v)); });
            var signed = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, signed.statusCode());
            assertTrue(signed.body().contains("\"games\""));
            var unsigned = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/v1/public/free")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unsigned.statusCode());
            assertEquals("", unsigned.body());
        } finally {
            server.stop();
            pipeline.close();
        }
    }
}
