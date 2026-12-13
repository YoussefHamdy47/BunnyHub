package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bunnys.bunnynexus.accounts.Logins;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.bunnys.bunnynexus.settings.DmSettings;
import org.bunnys.bunnynexus.settings.GuildSettingsView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Phase 3b (sections 5.4, 7.2, 7.3 and 10.2) through the real pipeline with signed requests: sessions, per-user rate
 * limits, write replay protection, the guild access rule, exact DTO key sets and the contract fixtures.
 */
class AccountRoutesTest {
    static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    static final String USER = "300000000000000001", OTHER_USER = "300000000000000002";
    static final String OWNED = "100000000000000001", NO_MANAGE = "100000000000000002", NOT_ADDED = "100000000000000003",
            STRANGER = "100000000000000009";
    static final String TOKEN = "A".repeat(43), OTHER_TOKEN = "B".repeat(43);

    final MutableClock clock = new MutableClock(NOW);
    final WebSessions sessions = mock(WebSessions.class);
    final Logins logins = mock(Logins.class);
    final FakeDiscord discord = new FakeDiscord();
    final Set<String> claimedNonces = new HashSet<>();
    final AtomicInteger lookups = new AtomicInteger();
    final List<Pipeline> opened = new ArrayList<>();
    /** The server page's last changes (section 7.6), as the contract fixture shows them. */
    static final List<org.bunnys.bunnynexus.settings.WebAudit.Change> changes = List.of(new org.bunnys.bunnynexus.settings.WebAudit.Change(
            NOW.minus(Duration.ofHours(2)), USER, "Bunny Owner", "free-games.save",
            "Major PC now posts Epic Games Store, Steam in #free-games, pinging @Free Games."));

    static WebSessions.Session session(String userId, String hash) {
        return new WebSessions.Session(hash, userId, "Bunny Owner", Optional.of("0123456789abcdef0123456789abcdef"),
                List.of(new WebSessions.GuildRef(OWNED, "Test Server", Optional.of("fedcba9876543210fedcba9876543210"), true),
                        new WebSessions.GuildRef(NO_MANAGE, "No Manage Server", Optional.empty(), false, WebSessions.Permission.ADMINISTRATOR),
                        new WebSessions.GuildRef(NOT_ADDED, "Bot Not Added", Optional.empty(), false)),
                NOW.minus(Duration.ofHours(1)), NOW.minus(Duration.ofMinutes(5)), NOW.plus(Duration.ofDays(3)), NOW.minus(Duration.ofMinutes(5)));
    }

    AccountRoutesTest() {
        when(sessions.find(TOKEN)).thenReturn(Optional.of(session(USER, WebSessions.hash(TOKEN))));
        when(sessions.find(OTHER_TOKEN)).thenReturn(Optional.of(session(OTHER_USER, WebSessions.hash(OTHER_TOKEN))));
    }

    /** The server state every contract fixture shows. */
    static GuildSettingsView.Snapshot snapshot() {
        String alerts = "200000000000000001", general = "200000000000000002", deals = "200000000000000003";
        var saved = List.of(new Subscription(OWNED, alerts, FreebieStore.EPIC, Optional.of("400000000000000001"), 6, true),
                new Subscription(OWNED, alerts, FreebieStore.STEAM, Optional.of("400000000000000001"), 6, true),
                new Subscription(OWNED, alerts, FreebieStore.ITCHIO, Optional.empty()));
        return GuildSettingsView.of(OWNED, saved, Optional.of(new GuildSettingsView.Picker(alerts, "500000000000000001")),
                Optional.of(new GuildSettingsView.DealsBoard(true, deals, DealRepository.Style.POSTS, Optional.empty(),
                        EnumSet.of(DealStore.STEAM), 24, Map.of(DealStore.PLAYSTATION, "400000000000000001"))),
                List.of(new GuildSettingsView.Channel(alerts, "free-games", false, Optional.empty()),
                        new GuildSettingsView.Channel(general, "announcements", true,
                                Optional.of("I need View Channel, Send Messages and Embed Links in #announcements."))),
                List.of(new GuildSettingsView.PingRole("400000000000000001", "Free Games", 0x5865F2, true, Optional.empty()),
                        new GuildSettingsView.PingRole("400000000000000002", "Quiet", 0, false,
                                Optional.of("@Quiet can't be pinged by me. Make it mentionable in Server Settings → Roles."))));
    }

    final class FakeDiscord implements DiscordView {
        final Map<String, MemberCheck> members = new HashMap<>(Map.of(OWNED + "|" + USER, MemberCheck.MANAGER, NO_MANAGE + "|" + USER, MemberCheck.NOT_MANAGER));
        final AtomicInteger memberCalls = new AtomicInteger();
        @Override public boolean connected() { return true; }
        @Override public int serverCount() { return 2; }
        @Override public Optional<GuildInfo> guild(String id) {
            if (id.equals(OWNED)) return Optional.of(new GuildInfo(OWNED, "Test Server", Optional.of("fedcba9876543210fedcba9876543210")));
            if (id.equals(NO_MANAGE)) return Optional.of(new GuildInfo(NO_MANAGE, "No Manage Server", Optional.empty()));
            return Optional.empty();
        }
        @Override public MemberCheck member(String guildId, String userId) {
            memberCalls.incrementAndGet();
            return members.getOrDefault(guildId + "|" + userId, MemberCheck.NOT_MEMBER);
        }
        @Override public Optional<GuildSettingsView.Snapshot> settings(String guildId, String userId) { return guildId.equals(OWNED) ? Optional.of(snapshot()) : Optional.empty(); }
    }

    static org.bunnys.bunnynexus.freebies.FreebieDmService.Status on(FreebieSection... sections) {
        return new org.bunnys.bunnynexus.freebies.FreebieDmService.Status(true, org.bunnys.bunnynexus.freebies.FreebieDmService.State.ON,
                new HashSet<>(List.of(sections)), "a".repeat(32), false, OptionalInt.of(2), Optional.empty(),
                Set.of(org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra.PS_PLUS_MONTHLY));
    }
    static org.bunnys.bunnynexus.freebies.FreebieDmService.Status off() {
        return new org.bunnys.bunnynexus.freebies.FreebieDmService.Status(true, org.bunnys.bunnynexus.freebies.FreebieDmService.State.OFF,
                Set.of(), "b".repeat(32), false, OptionalInt.empty(), Optional.empty());
    }
    static org.bunnys.bunnynexus.freebies.FreebieDmService.Status pending(Instant until) {
        return new org.bunnys.bunnynexus.freebies.FreebieDmService.Status(true, org.bunnys.bunnynexus.freebies.FreebieDmService.State.PENDING,
                Set.of(FreebieSection.PLAYSTATION), "c".repeat(32), false, OptionalInt.empty(), Optional.of(until));
    }

    Pipeline pipeline() {
        Router router = BotApi.routes(FakePublicData.standard(), List.of(), () -> new Health.Status(true, true));
        new AccountRoutes(logins, sessions, discord, new GuildAccess(discord, clock),
                user -> Optional.of(user.equals(USER) ? on(FreebieSection.MAJOR_PC, FreebieSection.MOBILE) : off()), guildId -> changes).register(router);
        var p = new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {},
                Pipeline.MAX_IN_FLIGHT, Pipeline.READ_BUDGET, false, clock,
                token -> { lookups.incrementAndGet(); return sessions.find(token); }, claimedNonces::add);
        opened.add(p);
        return p;
    }

    @AfterEach void close() { opened.forEach(Pipeline::close); }

    ApiResponse get(Pipeline p, String target, String token) {
        return p.handle(TestRequests.signed(clock).target(target).session(token).build());
    }

    static ApiResponse ok(Object dto) { return ApiResponse.json(200, Json.bytes(dto)); }

    static JsonNode json(ApiResponse r) throws IOException { return new ObjectMapper().readTree(r.bodyText()); }

    static Set<String> keys(JsonNode node) {
        Set<String> out = new TreeSet<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }

    // ---- sessions ----

    @Test void sessionRoutesNeedALiveSessionAndCheckTheTokenShapeFirst() throws IOException {
        var p = pipeline();
        for (String target : List.of("/internal/v1/session", "/internal/v1/guilds", "/internal/v1/guilds/" + OWNED, "/internal/v1/me/alerts")) {
            ApiResponse none = get(p, target, null);
            assertEquals(401, none.status(), target);
            assertEquals("no_session", json(none).get("error").asText());
            assertEquals(401, get(p, target, "short").status(), "malformed: " + target);
            assertEquals(401, get(p, target, "A".repeat(42) + "!").status());
        }
        assertEquals(0, lookups.get(), "no lookup for a missing or malformed token");
        ApiResponse forged = get(p, "/internal/v1/session", "C".repeat(43));
        assertEquals(401, forged.status(), "a well-formed but unknown (forged, expired or logged-out) token");
        assertEquals("no_session", json(forged).get("error").asText());
        assertEquals(1, lookups.get());
    }

    @Test void sessionShowsTheUserWithExactKeys() throws IOException {
        ApiResponse r = get(pipeline(), "/internal/v1/session", TOKEN);
        assertEquals(200, r.status());
        JsonNode body = json(r);
        assertEquals(Set.of("user", "expiresAt"), keys(body));
        assertEquals(Set.of("id", "name", "avatar"), keys(body.get("user")));
        assertEquals("https://cdn.discordapp.com/avatars/" + USER + "/0123456789abcdef0123456789abcdef.png", body.get("user").get("avatar").asText());
        assertEquals("2026-12-04T12:00:00Z", body.get("expiresAt").asText());
        assertEquals("no-store", r.headerValue("Cache-Control"));
    }

    @Test void logoutAndLogoutEverywhere() {
        var p = pipeline();
        assertEquals(204, p.handle(TestRequests.signed(clock).method("DELETE").target("/internal/v1/session").session(TOKEN).build()).status());
        verify(sessions).delete(TOKEN);
        assertEquals(204, p.handle(TestRequests.signed(clock).method("DELETE").target("/internal/v1/sessions").session(TOKEN).build()).status());
        verify(sessions).deleteAll(USER);
    }

    @Test void aReplayedWriteIsRefusedEvenAfterARestart() {
        var request = TestRequests.signed(clock).method("DELETE").target("/internal/v1/session").session(TOKEN);
        var first = request.build();
        assertEquals(204, pipeline().handle(first).status());
        // A fresh pipeline (a restarted bot: its in-memory nonce set is empty) with the same durable nonce store.
        assertEquals(401, pipeline().handle(request.build()).status());
        verify(sessions, times(1)).delete(TOKEN);
    }

    @Test void userReadsAreLimitedPerUser() {
        var p = pipeline();
        int ok = 0;
        for (int i = 0; i < RateLimiter.Limit.USER_READ.burst + 5; i++) if (get(p, "/internal/v1/session", TOKEN).status() == 200) ok++;
        assertEquals(RateLimiter.Limit.USER_READ.burst, ok, "the burst, then 429");
        ApiResponse limited = get(p, "/internal/v1/session", TOKEN);
        assertEquals(429, limited.status());
        assertNotNull(limited.headerValue("Retry-After"));
        assertEquals(200, get(p, "/internal/v1/session", OTHER_TOKEN).status(), "another user has their own bucket");
    }

    // ---- servers ----

    @Test void theServerListShowsWhereTheBotIs() throws IOException {
        JsonNode body = json(get(pipeline(), "/internal/v1/guilds", TOKEN));
        assertEquals(Set.of("guilds"), keys(body));
        assertEquals(3, body.get("guilds").size());
        for (JsonNode g : body.get("guilds")) assertEquals(Set.of("id", "name", "icon", "owner", "botPresent", "permission"), keys(g));
        assertEquals(List.of("owner", "administrator", "manage_server"),
                List.of(0, 1, 2).stream().map(i -> body.get("guilds").get(i).get("permission").asText()).toList());
        assertTrue(body.get("guilds").get(0).get("botPresent").asBoolean());
        assertFalse(body.get("guilds").get(2).get("botPresent").asBoolean());
    }

    @Test void theServerPageHasExactKeys() throws IOException {
        ApiResponse r = get(pipeline(), "/internal/v1/guilds/" + OWNED, TOKEN);
        assertEquals(200, r.status(), r.bodyText());
        JsonNode body = json(r);
        assertEquals(Set.of("id", "name", "icon", "v", "sections", "rolePicker", "dealsBoard", "channels", "roles", "changes"), keys(body));
        assertEquals(Set.of("at", "userId", "name", "action", "summary"), keys(body.get("changes").get(0)));
        assertTrue(body.get("v").asText().matches("[0-9a-f]{32}"));
        assertEquals(List.of("major-pc", "other-pc", "playstation", "xbox", "switch", "mobile"),
                java.util.stream.StreamSupport.stream(body.get("sections").spliterator(), false).map(s -> s.get("id").asText()).toList());
        JsonNode major = body.get("sections").get(0);
        assertEquals(Set.of("id", "name", "on", "channelId", "roleId", "reminderHours", "reminderPing", "launchers"), keys(major));
        assertEquals(Set.of("id", "name", "on", "channelId", "roleId"), keys(major.get("launchers").get(0)));
        assertEquals(Set.of("channelId"), keys(body.get("rolePicker")));
        assertEquals(Set.of("on", "channelId", "style", "roleId", "pingStores", "pingEveryHours", "consoleRoles"), keys(body.get("dealsBoard")));
        assertEquals("{\"playstation\":\"400000000000000001\",\"xbox\":null,\"nintendo\":null}", body.get("dealsBoard").get("consoleRoles").toString());
        assertEquals(Set.of("id", "name", "announcement", "canPost", "reason"), keys(body.get("channels").get(0)));
        assertEquals(Set.of("id", "name", "color", "pickable", "canPing", "reason"), keys(body.get("roles").get(0)));
        assertFalse(body.get("channels").get(1).get("canPost").asBoolean());
        assertTrue(body.get("channels").get(1).get("reason").asText().startsWith("I need View Channel"));
    }

    @Test void accessIsRefusedForOtherServers() throws IOException {
        var p = pipeline();
        ApiResponse stranger = get(p, "/internal/v1/guilds/" + STRANGER, TOKEN);
        assertEquals(403, stranger.status(), "a server not in my login");
        assertEquals("forbidden", json(stranger).get("error").asText());
        assertEquals(0, discord.memberCalls.get(), "refused before any Discord call");
        assertEquals(403, get(p, "/internal/v1/guilds/" + NO_MANAGE, TOKEN).status(), "a server where I lack Manage Server");
        assertEquals(404, get(p, "/internal/v1/guilds/" + NOT_ADDED, TOKEN).status(), "the bot isn't there");
        assertEquals(403, get(p, "/internal/v1/guilds/" + OWNED, OTHER_TOKEN).status(), "someone else's server id");
        assertEquals(404, get(p, "/internal/v1/guilds/12345", TOKEN).status(), "not an id: no route");
    }

    @Test void myAlerts() throws IOException {
        JsonNode body = json(get(pipeline(), "/internal/v1/me/alerts", TOKEN));
        assertEquals(Set.of("v", "enabled", "state", "sections", "full", "perDay", "sentToday", "pendingUntil", "extras"), keys(body));
        assertEquals("[\"major-pc\",\"mobile\"]", body.get("sections").toString());
        assertEquals("[\"psplus-monthly\"]", body.get("extras").toString());
        assertEquals(org.bunnys.bunnynexus.freebies.FreebieDm.DAILY_CAP, body.get("perDay").asInt(), "the cap comes from the bot");
        assertEquals(5, body.get("perDay").asInt());
        assertEquals("off", json(get(pipeline(), "/internal/v1/me/alerts", OTHER_TOKEN)).get("state").asText());
    }

    // ---- exchange ----

    @Test void theExchangeAnswersWithTheTokenOnlyOnce() throws IOException {
        var created = new WebSessions.Created("T".repeat(43), session(USER, WebSessions.hash("T".repeat(43))));
        when(logins.exchange(eq("code123456"), eq("v".repeat(43)), eq("http://localhost:3000/auth/callback"))).thenReturn(new Logins.LoggedIn(created));
        String body = "{\"code\":\"code123456\",\"codeVerifier\":\"" + "v".repeat(43) + "\",\"redirectUri\":\"http://localhost:3000/auth/callback\"}";
        ApiResponse r = pipeline().handle(TestRequests.signed(clock).method("POST").target("/internal/v1/auth/exchange").body(body).build());
        assertEquals(200, r.status(), r.bodyText());
        JsonNode json = json(r);
        assertEquals(Set.of("sessionToken", "expiresAt", "user"), keys(json));
        assertEquals("T".repeat(43), json.get("sessionToken").asText());
        assertEquals("no-store", r.headerValue("Cache-Control"));
        assertEquals(400, pipeline().handle(TestRequests.signed(clock).method("POST").target("/internal/v1/auth/exchange")
                .body("{\"code\":\"x\",\"codeVerifier\":\"y\",\"redirectUri\":\"z\",\"extra\":1}").build()).status(), "unknown field");
        when(logins.exchange(any(), any(), any())).thenReturn(new Logins.Refused(400, "bad_request", "This login code is no longer valid. Log in again.", 0));
        ApiResponse replay = pipeline().handle(TestRequests.signed(clock).method("POST").target("/internal/v1/auth/exchange").body(body).build());
        assertEquals(400, replay.status());
        assertEquals("bad_request", json(replay).get("error").asText());
    }

    // ---- contract (section 16) ----

    static final Path DIR = Path.of("contract");

    void check(String fixture, ApiResponse response, int status) throws IOException {
        assertEquals(status, response.status(), fixture + ": " + response.bodyText());
        JsonNode actual = new ObjectMapper().readTree(response.bodyText());
        Path file = DIR.resolve(fixture);
        if (ContractTest.WRITE) Files.writeString(file, ContractTest.MAPPER.writeValueAsString(actual) + "\n", StandardCharsets.UTF_8);
        assertTrue(Files.exists(file), file + " is missing; run with -Dbunny.contract.write=true");
        assertEquals(new ObjectMapper().readTree(Files.readString(file, StandardCharsets.UTF_8)), actual, fixture + " differs from the code");
    }

    @Test void everyAccountEndpointMatchesItsFixture() throws IOException {
        var p = pipeline();
        check("session.json", get(p, "/internal/v1/session", TOKEN), 200);
        check("guilds.json", get(p, "/internal/v1/guilds", TOKEN), 200);
        check("guild.json", get(p, "/internal/v1/guilds/" + OWNED, TOKEN), 200);
        check("me-alerts.json", get(p, "/internal/v1/me/alerts", TOKEN), 200);
        check("me-alerts-off.json", ok(AccountRoutes.alerts(off())), 200);
        check("me-alerts-pending.json", ok(AccountRoutes.alerts(pending(Instant.parse("2026-12-01T12:10:00Z")))), 200);
        check("error-no-session.json", get(p, "/internal/v1/session", null), 401);
        check("error-forbidden.json", get(p, "/internal/v1/guilds/" + NO_MANAGE, TOKEN), 403);
        var created = new WebSessions.Created("T".repeat(43), session(USER, WebSessions.hash("T".repeat(43))));
        when(logins.exchange(any(), any(), any())).thenReturn(new Logins.LoggedIn(created));
        check("auth-exchange.json", p.handle(TestRequests.signed(clock).method("POST").target("/internal/v1/auth/exchange")
                .body("{\"code\":\"code123456\",\"codeVerifier\":\"" + "v".repeat(43) + "\",\"redirectUri\":\"http://localhost:3000/auth/callback\"}").build()), 200);
    }
}
