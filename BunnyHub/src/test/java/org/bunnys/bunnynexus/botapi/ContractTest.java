package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Section 16, "Contract": every endpoint's response for a fixed fake state equals its fixture in {@code contract/},
 * which the website's tests also read. Changing a response shape means changing the fixture. Run with
 * {@code -Dbunny.contract.write=true} to rewrite the fixtures from the code (then review the diff).
 *
 * <p>Also the shared signing test vector ({@code contract/signing-vector.json}): fixed key, time, nonce, body and
 * session, whose canonical string and signature the website's tests assert too.
 */
class ContractTest {
    static final Path DIR = Path.of("contract");
    static final boolean WRITE = Boolean.getBoolean("bunny.contract.write");
    static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private final MutableClock clock = new MutableClock(FakePublicData.NOW);

    private Pipeline pipeline() {
        var data = FakePublicData.standard();
        var commands = List.of(new CommandList.Entry("/deals", "Current game deals"),
                new CommandList.Entry("/freegames setup", "Set up free-game alerts for this server"));
        Router router = BotApi.routes(data, commands, () -> new Health.Status(true, true));
        return new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {}, Pipeline.MAX_IN_FLIGHT,
                Pipeline.READ_BUDGET, false, clock);
    }

    private void check(String fixture, ApiResponse response, int status) throws IOException {
        assertEquals(status, response.status(), fixture);
        JsonNode actual = new ObjectMapper().readTree(response.bodyText());
        Path file = DIR.resolve(fixture);
        if (WRITE) {
            Files.createDirectories(DIR);
            Files.writeString(file, MAPPER.writeValueAsString(actual) + "\n", StandardCharsets.UTF_8);
        }
        assertTrue(Files.exists(file), file + " is missing; run with -Dbunny.contract.write=true");
        assertEquals(new ObjectMapper().readTree(Files.readString(file, StandardCharsets.UTF_8)), actual, fixture + " differs from the code");
    }

    @Test void everyEndpointMatchesItsFixture() throws IOException {
        var p = pipeline();
        check("public-free.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/free").build()), 200);
        check("public-free-epic.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/free?store=epic").build()), 200);
        check("public-deals.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/deals?limit=50").build()), 200);
        check("public-stats.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/stats").build()), 200);
        check("public-console.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/console").build()), 200);
        check("public-commands.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/commands").build()), 200);
        check("public-free-page.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/free/" + FakePublicData.CELESTE).build()), 200);
        check("public-free-page-ended.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/free/" + FakePublicData.OLD_QUEST).build()), 200);
        check("public-console-game.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/console/games/" + FakePublicData.XBOX_LEAVING).build()), 200);
        check("public-console-game-bare.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/console/games/" + FakePublicData.PS_PLUS_GAME).build()), 200);
        check("public-console-game-gone.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/console/games/" + FakePublicData.GONE).build()), 200);
        check("public-game.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/games/steam:1145360").build()), 200);
        check("error-bad-details-id.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/games/hades").build()), 400);
        check("health.json", p.handle(TestRequests.signed(clock).target("/internal/v1/health").build()), 200);
        check("error-bad-request.json", p.handle(TestRequests.signed(clock).target("/internal/v1/public/deals?limit=0").build()), 400);
        check("error-not-found.json", p.handle(TestRequests.signed(clock).target("/internal/v1/nope").build()), 404);
        check("error-rate-limited.json", ApiErrors.limited(1), 429);
    }

    // ---- the shared signing vector ----

    static final byte[] VECTOR_KEY = TestRequests.bytes(0);
    static final long VECTOR_TIME = 1764504000L;
    static final String VECTOR_NONCE = "AAECAwQFBgcICQoLDA0ODw";
    static final String VECTOR_METHOD = "PUT";
    static final String VECTOR_TARGET = "/internal/v1/me/alerts?source=web";
    static final String VECTOR_BODY = "{\"sections\":[\"console\",\"major-pc\"]}";
    /** 32 bytes (32 to 63), base64url: the shape of a real session token. */
    static final String VECTOR_SESSION = Base64.getUrlEncoder().withoutPadding().encodeToString(TestRequests.bytes(32));

    @Test void theSharedSigningVector() throws IOException {
        byte[] body = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);
        String canonical = Signatures.canonical(VECTOR_TIME, VECTOR_NONCE, VECTOR_METHOD, VECTOR_TARGET, body, VECTOR_SESSION);
        String signature = Signatures.sign(VECTOR_KEY, canonical);

        ObjectNode vector = MAPPER.createObjectNode();
        vector.put("description", "Section 5.2 request signing. Both test suites assert this canonical string and signature.");
        vector.put("keyId", 1);
        vector.put("keyBase64", Base64.getEncoder().encodeToString(VECTOR_KEY));
        vector.put("time", VECTOR_TIME);
        vector.put("nonce", VECTOR_NONCE);
        vector.put("method", VECTOR_METHOD);
        vector.put("target", VECTOR_TARGET);
        vector.put("body", VECTOR_BODY);
        vector.put("session", VECTOR_SESSION);
        vector.put("bodySha256", Signatures.sha256Hex(body));
        vector.put("sessionSha256", Signatures.sha256Hex(VECTOR_SESSION.getBytes(StandardCharsets.UTF_8)));
        vector.put("canonical", canonical);
        vector.put("signature", signature);
        vector.put("emptyBodySha256", Signatures.sha256Hex(new byte[0]));

        Path file = DIR.resolve("signing-vector.json");
        if (WRITE) Files.writeString(file, MAPPER.writeValueAsString(vector) + "\n", StandardCharsets.UTF_8);
        assertEquals(MAPPER.readTree(Files.readString(file, StandardCharsets.UTF_8)), MAPPER.readTree(MAPPER.writeValueAsString(vector)),
                "the signing rule changed");
        assertEquals(43, VECTOR_SESSION.length(), "a real session token's length (section 7.2)");
        assertEquals(16, Base64.getUrlDecoder().decode(VECTOR_NONCE).length);

        // And the bot accepts a request signed by the vector's rule.
        var vectorClock = new MutableClock(Instant.ofEpochSecond(VECTOR_TIME));
        var signatures = new Signatures(Map.of(1, VECTOR_KEY), vectorClock, vectorClock.instant().minusSeconds(60));
        Map<String, List<String>> headers = Map.of("x-bunny-key", List.of("1"), "x-bunny-time", List.of(String.valueOf(VECTOR_TIME)),
                "x-bunny-nonce", List.of(VECTOR_NONCE), "x-bunny-session", List.of(VECTOR_SESSION), "x-bunny-signature", List.of(signature));
        assertInstanceOf(Signatures.Verified.class, signatures.verify(VECTOR_METHOD, VECTOR_TARGET, body, n -> headers.getOrDefault(n, List.of())));
    }
}
