package org.bunnys.bunnynexus.accounts;

import com.mongodb.client.MongoCollection;
import okhttp3.*;
import okio.Buffer;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Section 16: {@code /auth/exchange} against a fake Discord (an OkHttp interceptor, nothing on the network): the
 * form-encoded exchange with PKCE, the scope check, the revoke, the redirect check, the server filter, and that only
 * the session's hash is stored and no secret, code, verifier or token reaches the log.
 */
class LoginsTest {
    static final String CLIENT_ID = "818157530336591882", SECRET = "client-secret-value-123456",
            CODE = "abcDEF1234567890code", VERIFIER = "verifier-" + "x".repeat(40), ACCESS = "access-token-value-987654",
            REDIRECT = "http://localhost:3000/auth/callback";

    final List<Request> calls = new CopyOnWriteArrayList<>();
    final List<String> bodies = new CopyOnWriteArrayList<>();
    final Map<String, Response.Builder> answers = new HashMap<>();
    final Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
    @SuppressWarnings("unchecked") final MongoCollection<Document> collection = mock(MongoCollection.class);
    final PrintStream realOut = System.out, realErr = System.err;
    final ByteArrayOutputStream logged = new ByteArrayOutputStream();
    String scope = "identify guilds";

    LoginsTest() {
        System.setOut(new PrintStream(logged, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(logged, true, StandardCharsets.UTF_8));
    }

    @AfterEach void restore() { System.setOut(realOut); System.setErr(realErr); }

    static Response.Builder json(int status, String body) {
        return new Response.Builder().code(status).message("x").protocol(Protocol.HTTP_1_1)
                .body(ResponseBody.create(body, MediaType.get("application/json")));
    }

    OkHttpClient client() {
        return new OkHttpClient.Builder().followRedirects(false).addInterceptor(chain -> {
            Request r = chain.request();
            calls.add(r);
            Buffer buffer = new Buffer();
            if (r.body() != null) r.body().writeTo(buffer);
            bodies.add(buffer.readUtf8());
            String path = r.url().encodedPath();
            Response.Builder answer = answers.get(path);
            if (answer == null) answer = switch (path) {
                case "/api/v10/oauth2/token" -> json(200, "{\"access_token\":\"" + ACCESS + "\",\"token_type\":\"Bearer\",\"expires_in\":604800,"
                        + "\"refresh_token\":\"refresh-should-be-ignored\",\"scope\":\"" + scope + "\"}");
                case "/api/v10/users/@me" -> json(200, "{\"id\":\"333644367539470337\",\"username\":\"bunny\",\"global_name\":\"Bunny\","
                        + "\"avatar\":\"0123456789abcdef0123456789abcdef\"}");
                case "/api/v10/users/@me/guilds" -> json(200, "[" +
                        "{\"id\":\"100000000000000001\",\"name\":\"Owned\",\"icon\":null,\"owner\":true,\"permissions\":\"0\"}," +
                        "{\"id\":\"100000000000000002\",\"name\":\"Admin\",\"icon\":null,\"owner\":false,\"permissions\":\"8\"}," +
                        "{\"id\":\"100000000000000003\",\"name\":\"Manager\",\"icon\":null,\"owner\":false,\"permissions\":\"32\"}," +
                        "{\"id\":\"100000000000000004\",\"name\":\"Member\",\"icon\":null,\"owner\":false,\"permissions\":\"104324673\"}," +
                        "{\"id\":\"100000000000000005\",\"name\":\"Unsigned\",\"icon\":null,\"owner\":false,\"permissions\":\"18446744073709551615\"}]");
                case "/api/v10/oauth2/token/revoke" -> json(200, "{}");
                default -> json(404, "{}");
            };
            return answer.request(r).build();
        }).build();
    }

    Logins logins(Optional<URI> dashboard) {
        return new Logins(new DiscordOAuth(client(), clock), new WebSessions(collection, clock), () -> Optional.of(CLIENT_ID), Optional.of(SECRET), dashboard);
    }

    Logins logins() { return logins(Optional.of(URI.create("http://localhost:3000"))); }

    Optional<Request> call(String path) { return calls.stream().filter(r -> r.url().encodedPath().equals(path)).findFirst(); }

    void awaitRevoke() throws InterruptedException {
        for (int i = 0; i < 100 && call("/api/v10/oauth2/token/revoke").isEmpty(); i++) TimeUnit.MILLISECONDS.sleep(20);
    }

    @Test void aLoginExchangesFormEncodedWithPkceAndRevokesAtOnce() throws Exception {
        var result = logins().exchange(CODE, VERIFIER, REDIRECT);
        assertInstanceOf(Logins.LoggedIn.class, result, result.toString());
        Request token = call("/api/v10/oauth2/token").orElseThrow();
        assertEquals("discord.com", token.url().host());
        assertEquals("application/x-www-form-urlencoded", token.body().contentType().type() + "/" + token.body().contentType().subtype());
        String form = bodies.get(calls.indexOf(token));
        for (String part : List.of("grant_type=authorization_code", "code=" + CODE, "code_verifier=" + VERIFIER, "client_id=" + CLIENT_ID,
                "redirect_uri=http%3A%2F%2Flocalhost%3A3000%2Fauth%2Fcallback"))
            assertTrue(form.contains(part), part);
        assertEquals("Bearer " + ACCESS, call("/api/v10/users/@me").orElseThrow().header("Authorization"));
        awaitRevoke();
        Request revoke = call("/api/v10/oauth2/token/revoke").orElseThrow();
        assertTrue(bodies.get(calls.indexOf(revoke)).contains("token=" + ACCESS));
    }

    @Test void onlyTheSessionHashIsStoredAndNothingFromDiscordsToken() {
        var result = (Logins.LoggedIn) logins().exchange(CODE, VERIFIER, REDIRECT);
        String token = result.created().token();
        assertTrue(WebSessions.wellFormed(token));
        ArgumentCaptor<Document> stored = ArgumentCaptor.forClass(Document.class);
        verify(collection).insertOne(stored.capture());
        String doc = stored.getValue().toJson();
        assertEquals(WebSessions.hash(token), stored.getValue().getString("_id"));
        for (String secret : List.of(token, ACCESS, "refresh-should-be-ignored", CODE, VERIFIER, SECRET)) assertFalse(doc.contains(secret), secret);
        assertEquals("333644367539470337", stored.getValue().getString("userId"));
    }

    @Test void serversKeptAreOwnerAdministratorOrManageServerParsedUnsigned() {
        var result = (Logins.LoggedIn) logins().exchange(CODE, VERIFIER, REDIRECT);
        assertEquals(List.of("100000000000000001", "100000000000000002", "100000000000000003", "100000000000000005"),
                result.created().session().guilds().stream().map(WebSessions.GuildRef::id).toList(),
                "owner, ADMINISTRATOR, MANAGE_GUILD and the full unsigned 64-bit value; a plain member is left out");
        assertEquals(List.of("owner", "administrator", "manage_server", "administrator"),
                result.created().session().guilds().stream().map(g -> g.permission().id()).toList(), "the highest permission, for display");
    }

    @Test void missingScopesAreRefusedAndTheTokenIsStillRevoked() throws Exception {
        scope = "identify";
        var result = logins().exchange(CODE, VERIFIER, REDIRECT);
        assertEquals(400, ((Logins.Refused) result).status());
        assertTrue(call("/api/v10/users/@me").isEmpty(), "nothing read without the scopes");
        awaitRevoke();
        assertTrue(call("/api/v10/oauth2/token/revoke").isPresent());
        verify(collection, never()).insertOne(any());
    }

    @Test void aWrongRedirectOrBadInputIsRefusedBeforeDiscordIsAsked() {
        for (var bad : List.of(new String[]{CODE, VERIFIER, "https://evil.example/auth/callback"}, new String[]{CODE, VERIFIER, "http://localhost:3000/auth/callback/"},
                new String[]{"no", VERIFIER, REDIRECT}, new String[]{CODE, "short", REDIRECT}, new String[]{CODE + "\n", VERIFIER, REDIRECT},
                new String[]{null, VERIFIER, REDIRECT})) {
            var result = logins().exchange(bad[0], bad[1], bad[2]);
            assertEquals(400, ((Logins.Refused) result).status(), Arrays.toString(bad));
        }
        assertTrue(calls.isEmpty());
        assertEquals(503, ((Logins.Refused) logins(Optional.empty()).exchange(CODE, VERIFIER, REDIRECT)).status(), "no DASHBOARD_URL: logins off");
    }

    @Test void aReplayedCodeIsRefused() {
        answers.put("/api/v10/oauth2/token", json(400, "{\"error\":\"invalid_grant\",\"error_description\":\"Invalid \\\"code\\\" in request.\"}"));
        var result = (Logins.Refused) logins().exchange(CODE, VERIFIER, REDIRECT);
        assertEquals(400, result.status());
        assertEquals("This login code is no longer valid. Log in again.", result.message());
        verify(collection, never()).insertOne(any());
    }

    @Test void discordsRateLimitIsPassedOnWithItsWait() {
        answers.put("/api/v10/oauth2/token", json(429, "{\"message\":\"You are being rate limited.\",\"retry_after\":3}").header("Retry-After", "3"));
        var result = (Logins.Refused) logins().exchange(CODE, VERIFIER, REDIRECT);
        assertEquals(503, result.status());
        assertEquals("discord_unavailable", result.code());
        assertEquals(3, result.retryAfter());
    }

    @Test void aHugeAnswerIsRefused() {
        answers.put("/api/v10/users/@me/guilds", json(200, "[" + "{\"id\":\"1\"},".repeat(10_000) + "{}]"));
        assertEquals(503, ((Logins.Refused) logins().exchange(CODE, VERIFIER, REDIRECT)).status());
    }

    @Test void onlyDiscordComResolves() {
        assertThrows(java.net.UnknownHostException.class, () -> DiscordOAuth.publicDiscord("evil.example"));
        assertThrows(java.net.UnknownHostException.class, () -> DiscordOAuth.publicDiscord("127.0.0.1"));
    }

    @Test void logsAfterLoginsCarryNoSecretCodeOrToken() throws Exception {
        String token = ((Logins.LoggedIn) logins().exchange(CODE, VERIFIER, REDIRECT)).created().token();
        answers.put("/api/v10/users/@me", json(500, "{\"message\":\"" + ACCESS + "\"}"));
        logins().exchange(CODE, VERIFIER, REDIRECT);
        answers.put("/api/v10/oauth2/token", json(400, "{\"error\":\"invalid_grant\"}"));
        var refused = logins().exchange(CODE, VERIFIER, REDIRECT);
        awaitRevoke();
        String all = logged.toString(StandardCharsets.UTF_8) + refused + calls.stream().map(Object::toString).toList().getFirst();
        for (String secret : List.of(SECRET, CODE, VERIFIER, ACCESS, token)) assertFalse(logged.toString(StandardCharsets.UTF_8).contains(secret), secret);
        assertFalse(refused.toString().contains(CODE));
        assertNotNull(all);
    }
}
