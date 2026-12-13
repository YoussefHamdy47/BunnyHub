package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Section 17, phase 1b, step 5, over real sockets: slow headers are cut off by the JDK limits, a client that never
 * reads holds no permit, and a dropped connection leaks no permit. Opens sockets, so like the other ITs it does not
 * run inside this machine's sandbox.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BrokenClientsIT {
    final Clock clock = Clock.systemUTC();
    final CountDownLatch holding = new CountDownLatch(1), release = new CountDownLatch(1);
    Pipeline pipeline;
    ApiServer server;
    int port;

    @BeforeAll void start() throws IOException {
        ApiResponse big = ApiResponse.json(200, ("{\"pad\":\"" + "x".repeat(4 * 1024 * 1024) + "\"}").getBytes(StandardCharsets.UTF_8));
        var router = BotApi.routes(FakePublicData.standard(), List.of(), () -> new Health.Status(true, true))
                .get("/internal/v1/test/big", Router.Kind.PUBLIC, RateLimiter.Limit.USER_READ, r -> big)
                .get("/internal/v1/test/hold", Router.Kind.PUBLIC, RateLimiter.Limit.USER_READ, r -> {
                    holding.countDown();
                    release.await(10, TimeUnit.SECONDS);
                    return ApiErrors.notFound();
                });
        pipeline = new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {}, Pipeline.MAX_IN_FLIGHT,
                java.time.Duration.ofSeconds(10), false, clock);
        server = ApiServer.start(InetAddress.getLoopbackAddress(), 0, pipeline);
        port = server.address().getPort();
    }

    @AfterAll void stop() {
        if (server != null) server.stop();
        if (pipeline != null) pipeline.close();
    }

    private String request(TestRequests.Builder b) {
        StringBuilder out = new StringBuilder(b.method + " " + b.target + " HTTP/1.1\r\nHost: 127.0.0.1\r\n");
        for (var h : b.headers(b.signature()).entrySet())
            if (!h.getKey().equals("Host")) for (String v : h.getValue()) out.append(h.getKey()).append(": ").append(v).append("\r\n");
        return out.toString();
    }

    private int statusOf(TestRequests.Builder b) throws IOException {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(10_000);
            s.getOutputStream().write((request(b) + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String head = new String(s.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
            return Integer.parseInt(head.substring(9, 12));
        }
    }

    /** Reads until the server closes; returns the seconds it took, or fails after {@code limit} seconds. */
    private static double secondsUntilClosed(Socket s, int limitSeconds) throws IOException {
        long started = System.nanoTime();
        s.setSoTimeout(limitSeconds * 1000);
        InputStream in = s.getInputStream();
        try {
            while (in.read() >= 0) { /* drain */ }
        } catch (SocketTimeoutException e) {
            fail("still open after " + limitSeconds + " s");
        } catch (SocketException reset) {
            // Closed with a reset: also closed.
        }
        return (System.nanoTime() - started) / 1e9;
    }

    @Test void slowHeadersAreCutOffByMaxReqTime() throws Exception {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            OutputStream out = s.getOutputStream();
            out.write("GET /internal/v1/health HTTP/1.1\r\nHost: 127.0.0.1\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread dribble = Thread.ofVirtual().start(() -> {
                try {
                    for (int i = 0; i < 60; i++) {
                        out.write('X');
                        out.flush();
                        Thread.sleep(500);
                    }
                } catch (Exception closed) {
                    // The server hung up: what we want.
                }
            });
            double seconds = secondsUntilClosed(s, 20);
            dribble.interrupt();
            assertTrue(seconds <= 5, "cut off after " + seconds + " s (maxReqTime 3 s plus the JDK's timer tick)");
        }
        assertEquals(0, pipeline.inFlight());
        assertEquals(200, statusOf(TestRequests.signed(clock).target("/internal/v1/health")), "the server still answers");
    }

    @Test void aClientThatNeverReadsHoldsNoPermitAndIsCutOff() throws Exception {
        List<Socket> stuck = new ArrayList<>();
        try {
            for (int i = 0; i < Pipeline.MAX_IN_FLIGHT + 8; i++) {
                Socket s = new Socket(InetAddress.getLoopbackAddress(), port);
                s.setReceiveBufferSize(1024);
                s.getOutputStream().write((request(TestRequests.signed(clock).target("/internal/v1/test/big")) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                stuck.add(s);
            }
            Thread.sleep(1_000);
            assertEquals(0, pipeline.inFlight(), "40 clients not reading 4 MB each hold no permit");
            assertEquals(200, statusOf(TestRequests.signed(clock).target("/internal/v1/health")), "others are served at once");
            // Still not reading 32 s later: maxRspTime (30 s) must have ended the write, so what arrives is cut short.
            Thread.sleep(32_000);
            Socket first = stuck.getFirst();
            first.setSoTimeout(5_000);
            long received = 0;
            try {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = first.getInputStream().read(buf)) >= 0; ) received += n;
            } catch (SocketException reset) {
                // Closed with a reset.
            } catch (SocketTimeoutException open) {
                fail("the connection was still open after 37 s");
            }
            assertTrue(received < 4 * 1024 * 1024, "the response was cut off, not completed: " + received + " bytes");
        } finally {
            for (Socket s : stuck) s.close();
        }
    }

    @Test void droppedConnectionsLeakNoPermit() throws Exception {
        // Mid-body: headers promise 1,000 bytes, ten arrive, then the client is gone.
        for (int i = 0; i < 50; i++) {
            try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
                var b = TestRequests.signed(clock).method("PUT").target("/internal/v1/test/hold").body("{\"a\":1}");
                s.getOutputStream().write((request(b) + "Content-Length: 1000\r\n\r\n0123456789").getBytes(StandardCharsets.US_ASCII));
            }
        }
        // Mid-handler: the request is in flight when the client leaves.
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.getOutputStream().write((request(TestRequests.signed(clock).target("/internal/v1/test/hold")) + "\r\n").getBytes(StandardCharsets.US_ASCII));
            assertTrue(holding.await(10, TimeUnit.SECONDS));
            assertEquals(1, pipeline.inFlight());
        }
        release.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (pipeline.inFlight() != 0 && System.nanoTime() < deadline) Thread.sleep(50);
        assertEquals(0, pipeline.inFlight(), "the in-flight count returns to 0");
        assertEquals(200, statusOf(TestRequests.signed(clock).target("/internal/v1/health")));
    }
}
