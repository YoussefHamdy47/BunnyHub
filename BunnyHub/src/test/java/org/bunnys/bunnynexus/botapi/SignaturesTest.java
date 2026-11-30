package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.bunnys.bunnynexus.botapi.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 5.2 and 16: a valid request passes; every change to what was signed, and every replay, is refused. */
class SignaturesTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));
    private final Signatures signatures = new Signatures(Map.of(1, KEY_1, 2, KEY_2), clock, clock.instant().minusSeconds(60));

    private Signatures.Result verify(TestRequests.Builder b, Map<String, List<String>> headers, String method, String target, byte[] body) {
        return signatures.verify(method, target, body, b.lookup(headers));
    }

    private Signatures.Result verify(TestRequests.Builder b) {
        return verify(b, b.headers(b.signature()), b.method, b.target, b.body);
    }

    /** Signs {@code b}, applies {@code change} to what is sent, and returns the verdict. */
    private Signatures.Failure refusedAfter(TestRequests.Builder b, Consumer<TestRequests.Builder> change) {
        String signature = b.signature();
        change.accept(b);
        var result = verify(b, b.headers(signature), b.method, b.target, b.body);
        return assertInstanceOf(Signatures.Refused.class, result).failure();
    }

    private TestRequests.Builder post() {
        return signed(clock).method("PUT").target("/internal/v1/me/alerts?x=1").body("{\"sections\":[\"console\"]}").session("s".repeat(43));
    }

    @Test void aValidRequestPasses() {
        var verified = assertInstanceOf(Signatures.Verified.class, verify(post()));
        assertEquals(1, verified.keyId());
        assertEquals("s".repeat(43), verified.session().orElseThrow());
        assertInstanceOf(Signatures.Verified.class, verify(signed(clock)), "no body, no session");
    }

    @Test void aWrongKeyIsRefused() {
        var b = post().key(1, KEY_2);
        assertEquals(Signatures.Failure.BAD_SIGNATURE, assertInstanceOf(Signatures.Refused.class, verify(b)).failure());
        assertEquals(Signatures.Failure.UNKNOWN_KEY, assertInstanceOf(Signatures.Refused.class, verify(post().key(3, KEY_1))).failure());
    }

    @Test void changingTheBodyPathQueryOrMethodIsRefused() {
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.body("{\"sections\":[\"mobile\"]}")));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.body = new byte[0]));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.target("/internal/v1/me/reminders?x=1")));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.target("/internal/v1/me/alerts?x=2")));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.target("/internal/v1/me/alerts")));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.method("POST")));
    }

    @Test void changingAddingOrRemovingTheSessionIsRefused() {
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.session("t".repeat(43))));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(post(), b -> b.session(null)));
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(signed(clock), b -> b.session("s".repeat(43))));
    }

    @Test void aTimeOutsideThirtySecondsIsRefused() {
        long now = clock.instant().getEpochSecond();
        assertInstanceOf(Signatures.Verified.class, verify(signed(clock).time(now - 30)));
        assertInstanceOf(Signatures.Verified.class, verify(signed(clock).time(now + 30)));
        assertEquals(Signatures.Failure.OUTSIDE_WINDOW, assertInstanceOf(Signatures.Refused.class, verify(signed(clock).time(now - 31))).failure());
        assertEquals(Signatures.Failure.OUTSIDE_WINDOW, assertInstanceOf(Signatures.Refused.class, verify(signed(clock).time(now + 31))).failure());
        assertEquals(Signatures.Failure.BAD_SIGNATURE, refusedAfter(signed(clock), b -> b.time(now - 1)), "the time is signed");
    }

    @Test void aReusedNonceIsRefusedForSixtySeconds() {
        var b = signed(clock);
        var headers = b.headers(b.signature());
        assertInstanceOf(Signatures.Verified.class, verify(b, headers, b.method, b.target, b.body));
        assertEquals(Signatures.Failure.REPLAYED_NONCE,
                assertInstanceOf(Signatures.Refused.class, verify(b, headers, b.method, b.target, b.body)).failure());
        clock.advance(Signatures.NONCE_KEPT.plusSeconds(1));
        assertEquals(0, signatures.nonces(), "forgotten after 60 s (by then the time check refuses the old request)");
        assertEquals(Signatures.Failure.OUTSIDE_WINDOW,
                assertInstanceOf(Signatures.Refused.class, verify(b, headers, b.method, b.target, b.body)).failure());
    }

    @Test void onlyVerifiedRequestsAreRemembered() {
        for (int i = 0; i < 100; i++) refusedAfter(signed(clock), b -> b.body("{}"));
        assertEquals(0, signatures.nonces(), "unsigned floods cannot fill the nonce set");
    }

    @Test void keyRotationAcceptsBothKeys() {
        assertInstanceOf(Signatures.Verified.class, verify(post().key(1, KEY_1)));
        var two = assertInstanceOf(Signatures.Verified.class, verify(post().key(2, KEY_2)));
        assertEquals(2, two.keyId());
        assertEquals(Signatures.Failure.BAD_SIGNATURE, assertInstanceOf(Signatures.Refused.class, verify(post().key(2, KEY_1))).failure());
        var onlyTwo = new Signatures(Map.of(2, KEY_2), clock, clock.instant().minusSeconds(60));
        var b = post();
        assertEquals(Signatures.Failure.UNKNOWN_KEY, assertInstanceOf(Signatures.Refused.class,
                onlyTwo.verify(b.method, b.target, b.body, b.lookup(b.headers(b.signature())))).failure(), "key 1 removed");
    }

    @Test void missingRepeatedOrMalformedHeadersAreRefused() {
        for (String name : List.of("X-Bunny-Key", "X-Bunny-Time", "X-Bunny-Nonce", "X-Bunny-Signature")) {
            var b = signed(clock);
            var headers = new java.util.LinkedHashMap<>(b.headers(b.signature()));
            headers.remove(name);
            assertEquals(Signatures.Failure.MISSING_HEADER,
                    assertInstanceOf(Signatures.Refused.class, verify(b, headers, b.method, b.target, b.body)).failure(), name);
        }
        var twice = signed(clock).header("x-bunny-signature", "A".repeat(43));
        assertEquals(Signatures.Failure.REPEATED_HEADER, assertInstanceOf(Signatures.Refused.class, verify(twice)).failure());
        assertEquals(Signatures.Failure.BAD_NONCE, assertInstanceOf(Signatures.Refused.class, verify(signed(clock).nonce("short"))).failure());
        var badTime = signed(clock);
        var headers = new java.util.LinkedHashMap<>(badTime.headers(badTime.signature()));
        headers.put("X-Bunny-Time", List.of("12:00"));
        assertEquals(Signatures.Failure.BAD_TIME,
                assertInstanceOf(Signatures.Refused.class, verify(badTime, headers, badTime.method, badTime.target, badTime.body)).failure());
        var badSig = signed(clock);
        var sigHeaders = new java.util.LinkedHashMap<>(badSig.headers("not base64url!"));
        assertEquals(Signatures.Failure.BAD_SIGNATURE,
                assertInstanceOf(Signatures.Refused.class, verify(badSig, sigHeaders, badSig.method, badSig.target, badSig.body)).failure());
    }

    @Test void canonicalFollowsSection52() {
        String canonical = Signatures.canonical(1764504000L, "AAAAAAAAAAAAAAAAAAAAAA", "GET", "/internal/v1/public/free?store=epic", new byte[0], null);
        assertEquals("1764504000\nAAAAAAAAAAAAAAAAAAAAAA\nGET\n/internal/v1/public/free?store=epic\n"
                + "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855\n", canonical, "no body: SHA-256 of \"\"; no session: empty line");
        assertTrue(Signatures.canonical(1, "n", "GET", "/", new byte[0], "tok").endsWith(Signatures.sha256Hex("tok".getBytes(StandardCharsets.UTF_8))));
    }

    @Test void aFullNonceSetRefusesInsteadOfForgetting() {
        var small = new Signatures(Map.of(1, KEY_1), clock, clock.instant().minusSeconds(60));
        for (int i = 0; i < Signatures.MAX_NONCES; i++) {
            var b = signed(clock);
            assertInstanceOf(Signatures.Verified.class, small.verify(b.method, b.target, b.body, b.lookup(b.headers(b.signature()))));
        }
        var b = signed(clock);
        assertEquals(Signatures.Failure.NONCE_SET_FULL, assertInstanceOf(Signatures.Refused.class,
                small.verify(b.method, b.target, b.body, b.lookup(b.headers(b.signature())))).failure());
        clock.advance(Duration.ofSeconds(61));
        var later = signed(clock);
        assertInstanceOf(Signatures.Verified.class, small.verify(later.method, later.target, later.body, later.lookup(later.headers(later.signature()))));
    }
}
