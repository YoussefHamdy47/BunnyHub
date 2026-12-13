package org.bunnys.bunnynexus.botapi;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import org.bunnys.bunnynexus.accounts.Logins;
import org.bunnys.bunnynexus.accounts.UserData;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.settings.DmSettings;
import org.bunnys.bunnynexus.settings.PersonalSettings;
import org.bunnys.bunnynexus.settings.SettingResult;
import org.bunnys.bunnynexus.settings.WebAudit;
import org.bunnys.bunnynexus.settings.WebSettings;
import org.bunnys.utils.BunnyLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.bunnys.bunnynexus.botapi.AccountRoutesTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Phase 3c (sections 4.1, 5.3, 5.4, 7.5, 10.2 and 11.2) through the real signed pipeline: every write endpoint's
 * success, its strict body, every refusal (access, 409, 422, kill switch, each bucket), replays, and the fixtures.
 * The shared settings services are faked here; their own rules are tested in {@code settings/}.
 */
class WriteRoutesTest {
    static final String CHANNEL = "200000000000000001", ROLE = "400000000000000001";
    final MutableClock clock = new MutableClock(NOW);
    final WebSessions sessions = mock(WebSessions.class);
    final FakeSettings settings = new FakeSettings();
    final FakePersonal personal = new FakePersonal();
    final UserData data = mock(UserData.class);
    final WebStats stats = new WebStats();
    final Set<String> claimedNonces = new HashSet<>();
    final AtomicBoolean writesOn = new AtomicBoolean(true);
    final List<Pipeline> opened = new ArrayList<>();
    final AccountRoutesTest reads = new AccountRoutesTest();

    WriteRoutesTest() {
        when(sessions.find(TOKEN)).thenAnswer(a -> Optional.of(loggedIn(session(USER, WebSessions.hash(TOKEN)))));
        when(sessions.find(OTHER_TOKEN)).thenAnswer(a -> Optional.of(loggedIn(session(OTHER_USER, WebSessions.hash(OTHER_TOKEN)))));
        when(data.view(eq(USER), any())).thenReturn(new UserData.View(true, 2, false, 2, List.of(
                new org.bunnys.bunnynexus.accounts.WebSessions.Login(java.time.Instant.parse("2026-11-30T10:00:00Z"), java.time.Instant.parse("2026-12-01T09:00:00Z"), true),
                new org.bunnys.bunnynexus.accounts.WebSessions.Login(java.time.Instant.parse("2026-11-28T18:30:00Z"), java.time.Instant.parse("2026-11-29T07:00:00Z"), false))));
        Map<String, Object> export = new LinkedHashMap<>();
        export.put("exportedAt", "2026-12-01T12:00:00Z");
        export.put("user", Map.of("id", USER));
        export.put("dmAlerts", Map.of("state", "ACTIVE"));
        export.put("dmMessages", List.of());
        export.put("dmMessageEdits", List.of());
        export.put("studyAccount", null);
        export.put("studyTimer", null);
        export.put("pastSemesters", List.of(Map.of("archivedAt", "2026-06-01T12:00:00Z")));
        export.put("promoPreferences", null);
        export.put("sessions", List.of());
        export.put("serverChanges", List.of());
        export.put("otherRecords", List.of());
        when(data.export(eq(USER), any())).thenReturn(export);
        when(data.delete(USER)).thenReturn(new UserData.Deleted(true, true, 2, false, 1, 3, 4, 0));
    }

    /** How long ago the session's Discord login was (audit finding 5). */
    Duration loginAge = Duration.ofMinutes(1);

    WebSessions.Session loggedIn(WebSessions.Session s) {
        return new WebSessions.Session(s.hash(), s.userId(), s.name(), s.avatar(), s.guilds(), s.createdAt(), s.seenAt(), s.expiresAt(),
                clock.instant().minus(loginAge));
    }

    /** Records every call; answers {@link #next}. */
    static final class FakeSettings implements WebSettings {
        final List<String> calls = new ArrayList<>();
        Object lastChange;
        Outcome next = new Done("Major PC now posts Epic Games Store, Steam in #free-games, pinging @Free Games.", snapshot());

        Outcome call(String what, String guildId, String v, Actor actor, Object change) {
            calls.add(what + " " + guildId + " " + v + " " + actor.userId() + " " + actor.name());
            lastChange = change;
            return next;
        }

        @Override public Outcome saveSection(String g, String v, Actor a, SectionChange c) { return call("section", g, v, a, c); }
        @Override public Outcome turnOffSection(String g, String v, Actor a, FreebieSection s) { return call("off", g, v, a, s); }
        @Override public Outcome launcherPing(String g, String v, Actor a, FreebieStore l, Optional<String> r) { return call("ping", g, v, a, List.of(l, r)); }
        @Override public Outcome postRolePicker(String g, String v, Actor a, String c) { return call("picker", g, v, a, c); }
        @Override public Outcome saveDealsBoard(String g, String v, Actor a, DealsChange c) { return call("deals", g, v, a, c); }
        @Override public Outcome turnOffDealsBoard(String g, String v, Actor a) { return call("deals-off", g, v, a, null); }
        @Override public Outcome dealsAutoSetup(String g, String v, Actor a) { return call("deals-auto", g, v, a, null); }
        @Override public Outcome setUpEverything(String g, String v, Actor a, boolean reuse) { return call("everything", g, v, a, reuse); }
        @Override public List<WebAudit.Change> recent(String g) { return AccountRoutesTest.changes; }
    }

    static final String ALERTS = "{\"v\":\"" + "a".repeat(32) + "\",\"sections\":[\"major-pc\"]}";

    static final class FakePersonal implements PersonalSettings {
        final List<String> calls = new ArrayList<>();
        DmSettings.Answer alerts = new DmSettings.Answer(DmSettings.Outcome.DONE, "**Free-game DMs are on** for **Major PC launchers**. Check your DMs for the confirmation.");
        DmSettings.Answer test = new DmSettings.Answer(DmSettings.Outcome.DONE, DmSettings.TEST_SENT);
        Optional<DmSettings.TurnedOff> off = Optional.of(new DmSettings.TurnedOff("Done. You won't get free-game DMs any more. `/free-games dms` turns them back on.", 0));
        org.bunnys.bunnynexus.freebies.FreebieDmService.Status status = AccountRoutesTest.on(FreebieSection.MAJOR_PC);
        boolean unreadable, starting;

        @Override public Optional<org.bunnys.bunnynexus.freebies.FreebieDmService.Status> status(String userId) {
            if (unreadable) throw new com.mongodb.MongoException("down");
            return starting ? Optional.empty() : Optional.of(status);
        }
        @Override public Optional<DmSettings.Answer> setAlerts(String userId, String v, Set<FreebieSection> sections) {
            calls.add("alerts " + userId + " " + v + " " + sections); return Optional.of(alerts);
        }
        @Override public Optional<DmSettings.TurnedOff> turnOff(String userId) {
            calls.add("off " + userId); status = AccountRoutesTest.off(); return off;
        }
        @Override public String round(String userId) { return "r"; }
        @Override public Optional<DmSettings.Answer> testDm(String userId, String round) { calls.add("test " + userId); return Optional.of(test); }
    }

    RateLimiter limiter;
    UserLane lane = UserLane.of((user, run) -> run.run(), (user, run) -> run.run());

    Pipeline pipeline() {
        Router router = BotApi.routes(FakePublicData.standard(), List.of(), () -> new Health.Status(true, true));
        var discord = reads.discord;
        var access = new GuildAccess(discord, clock);
        RateLimiter limiter = this.limiter = new RateLimiter(clock);
        new AccountRoutes(mock(Logins.class), sessions, discord, access, personal::status, settings::recent).register(router);
        new WriteRoutes(settings, personal, data, stats, discord, access, limiter, lane, sessions::find, clock).register(router);
        var p = new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), limiter, o -> {},
                Pipeline.MAX_IN_FLIGHT, Pipeline.READ_BUDGET, false, clock, sessions::find, claimedNonces::add, writesOn::get);
        opened.add(p);
        return p;
    }

    @AfterEach void close() { opened.forEach(Pipeline::close); }

    static final String V = snapshot().version();
    static final String GUILD = "/internal/v1/guilds/" + OWNED;
    static final String SECTION = "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\",\"roleId\":\"" + ROLE + "\",\"launchers\":[\"epic\",\"steam\"],"
            + "\"reminderHours\":6,\"reminderPing\":true,\"keepLauncherPings\":false,\"postCurrent\":\"auto\"}";
    static final String DEALS = "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\",\"style\":\"posts\",\"roleId\":null,\"pingStores\":[\"steam\"],\"pingEveryHours\":24}";

    /** Requests are spaced so the per-user write bucket refills, except in the bucket tests. */
    Duration pace = Duration.ofSeconds(10);

    ApiResponse send(Pipeline p, String method, String target, String body, String token) {
        clock.advance(pace);
        var b = TestRequests.signed(clock).method(method).target(target).session(token);
        if (body != null) b.body(body);
        return p.handle(b.build());
    }

    ApiResponse send(Pipeline p, String method, String target, String body) { return send(p, method, target, body, TOKEN); }

    /** Every server write with a valid body. */
    List<String[]> serverWrites() {
        String v = "{\"v\":\"" + V + "\"}";
        return List.of(new String[]{"PUT", GUILD + "/free-games/major-pc", SECTION, "section"},
                new String[]{"DELETE", GUILD + "/free-games/playstation", v, "off"},
                new String[]{"PUT", GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}", "picker"},
                new String[]{"PUT", GUILD + "/channel-pings", "{\"v\":\"" + V + "\",\"launcher\":\"epic\",\"roleId\":\"" + ROLE + "\"}", "ping"},
                new String[]{"PUT", GUILD + "/deals-board", DEALS, "deals"},
                new String[]{"DELETE", GUILD + "/deals-board", v, "deals-off"},
                new String[]{"POST", GUILD + "/deals-board/auto-setup", v, "deals-auto"},
                new String[]{"POST", GUILD + "/setup-everything", "{\"v\":\"" + V + "\",\"reuseExisting\":true}", "everything"});
    }

    // ---- success ----

    @Test void everyServerWriteRunsItsSharedServiceAndReturnsTheNewSettings() throws IOException {
        for (String[] w : serverWrites()) {
            var p = pipeline();
            settings.calls.clear();
            ApiResponse r = send(p, w[0], w[1], w[2]);
            assertEquals(200, r.status(), w[1] + ": " + r.bodyText());
            JsonNode body = json(r);
            assertEquals(Set.of("message", "guild"), keys(body), w[1]);
            assertEquals(V, body.get("guild").get("v").asText());
            assertEquals(1, body.get("guild").get("changes").size());
            assertEquals(List.of(w[3] + " " + OWNED + " " + V + " " + USER + " Bunny Owner"), settings.calls, w[1]);
            assertEquals("no-store", r.headerValue("Cache-Control"));
        }
    }

    @Test void theSectionBodyBecomesTheDiscordFormsChoices() {
        assertEquals(200, send(pipeline(), "PUT", GUILD + "/free-games/major-pc", SECTION).status());
        assertEquals(new WebSettings.SectionChange(FreebieSection.MAJOR_PC, CHANNEL, Optional.of(ROLE), Set.of(FreebieStore.EPIC, FreebieStore.STEAM),
                false, 6, true, FreebieCatchUp.AUTO), settings.lastChange);
        assertEquals(200, send(pipeline(), "PUT", GUILD + "/deals-board", DEALS).status());
        assertEquals(new WebSettings.DealsChange(CHANNEL, DealRepository.Style.POSTS, Optional.empty(), Set.of(DealStore.STEAM), 24), settings.lastChange);
    }

    @Test void aSaveNeedsAVersionAndAtLeastOneChoice() throws IOException {
        var p = pipeline();
        for (String body : List.of("{\"sections\":[\"major-pc\"]}", "{\"v\":null,\"sections\":[\"major-pc\"]}", "{\"v\":\"1\",\"sections\":[\"major-pc\"]}",
                "{\"sections\":[]}", "{\"v\":\"" + "a".repeat(32) + "\",\"sections\":[]}", "{\"v\":\"" + "a".repeat(32) + "\"}"))
            assertEquals(400, send(p, "PUT", "/internal/v1/me/alerts", body).status(), body);
        assertTrue(personal.calls.isEmpty(), "nothing reached the subscription, least of all a Turn Off");
    }

    @Test void everyReasonAndTheConflictAreNamed() throws IOException {
        var p = pipeline();
        for (var outcome : DmSettings.Outcome.values()) {
            if (outcome == DmSettings.Outcome.DONE) continue;
            limiter = new RateLimiter(clock); p = pipeline();
            personal.alerts = personal.test = new DmSettings.Answer(outcome, "Why.");
            for (var answer : List.of(send(p, "PUT", "/internal/v1/me/alerts", ALERTS), send(p, "POST", "/internal/v1/me/alerts/test", null))) {
                if (outcome == DmSettings.Outcome.CONFLICT) {
                    assertEquals(409, answer.status());
                    assertEquals(Set.of("error", "message", "alerts"), keys(json(answer)));
                } else {
                    assertEquals(422, answer.status());
                    assertEquals(outcome.name().toLowerCase(Locale.ROOT), json(answer).get("reason").asText());
                }
            }
        }
    }

    @Test void turningOffHasItsOwnAllowanceAndIsNeverBlockedOrPaused() throws IOException {
        pace = Duration.ZERO;
        var p = pipeline();
        // Far past the write limit and its strikes: changes are blocked for an hour.
        for (int i = 0; i < 60; i++) send(p, "PUT", "/internal/v1/me/alerts", ALERTS);
        for (int i = 0; i < 6; i++) send(p, "POST", "/internal/v1/me/alerts/test", null);
        assertEquals(429, send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status());
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/alerts", null).status(), "turns DMs off");
        int ok = 0;
        for (int i = 0; i < 20; i++) if (send(p, "DELETE", "/internal/v1/me/alerts", null).status() == 200) ok++;
        assertEquals(RateLimiter.Limit.TURN_OFF.burst, ok, "repeats while already off are limited");
        clock.advance(Duration.ofMinutes(1));
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/alerts", null).status());
        assertEquals(429, send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status(), "still blocked");
    }

    @Test void aTurnOffThatTurnsDmsOffIsNeverLimited() throws IOException {
        pace = Duration.ZERO;
        var p = pipeline();
        // Spam while already off uses up the allowance...
        personal.status = AccountRoutesTest.off();
        for (int i = 0; i < 30; i++) send(p, "DELETE", "/internal/v1/me/alerts", null);
        assertEquals(429, send(p, "DELETE", "/internal/v1/me/alerts", null).status(), "spam while off is limited");
        int before = personal.calls.size();
        // ...and then DMs are turned on (in Discord, another tab): turning them off still works at once.
        personal.status = AccountRoutesTest.on(FreebieSection.MAJOR_PC);
        var first = send(p, "DELETE", "/internal/v1/me/alerts", null);
        assertEquals(200, first.status());
        assertEquals(List.of("off " + AccountRoutesTest.USER), personal.calls.subList(before, personal.calls.size()));
        // 20 quick presses while on: the first turns DMs off; none is refused while there was something to turn off.
        personal.status = AccountRoutesTest.on(FreebieSection.MAJOR_PC);
        clock.advance(Duration.ofMinutes(1));
        var answers = new ArrayList<Integer>();
        for (int i = 0; i < 20; i++) answers.add(send(p, "DELETE", "/internal/v1/me/alerts", null).status());
        assertEquals(200, answers.get(0));
        assertEquals(RateLimiter.Limit.TURN_OFF.burst, answers.subList(1, 20).stream().filter(s -> s == 200).count(), answers.toString());
    }

    @Test void tooManyTurnOffsDoNotBlockSaves() throws IOException {
        pace = Duration.ZERO;
        var p = pipeline();
        for (int i = 0; i < 60; i++) send(p, "DELETE", "/internal/v1/me/alerts", null);
        assertEquals(200, send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status());
    }

    @Test void turningOffWaitsForNothingElseOfThePersons() throws IOException {
        lane = UserLane.of((user, run) -> { throw new java.util.concurrent.RejectedExecutionException(); }, (user, run) -> { throw new java.util.concurrent.RejectedExecutionException(); });
        var p = pipeline();
        assertEquals(503, send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status());
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/alerts", null).status());
    }

    @Test void offIsNeverReportedAsAFailureAndWhatMayStillArriveIsSaidEveryTime() throws IOException {
        var p = pipeline();
        personal.off = Optional.of(new DmSettings.TurnedOff("DMs are off. One message already being sent may still arrive.", 1));
        for (int i = 0; i < 2; i++) {
            JsonNode off = json(send(p, "DELETE", "/internal/v1/me/alerts", null));
            assertEquals(Set.of("message", "alerts", "stillSending"), keys(off));
            assertEquals(1, off.get("stillSending").asInt());
            assertEquals("off", off.get("alerts").get("state").asText());
        }
        personal.unreadable = true;
        ApiResponse unread = send(p, "DELETE", "/internal/v1/me/alerts", null);
        assertEquals(200, unread.status(), "saved, though it couldn't be read back");
        assertTrue(json(unread).get("alerts").isNull());
        personal.unreadable = false;
        personal.off = Optional.empty();
        assertEquals(503, send(p, "DELETE", "/internal/v1/me/alerts", null).status(), "the bot is starting: not turned off yet, and it says so");
        assertEquals(400, send(p, "DELETE", "/internal/v1/me/alerts", "{\"userId\":\"" + OTHER_USER + "\"}").status());
    }

    @Test void whileAlertsStartTheDataPageDoesNotSayOff() throws IOException {
        personal.starting = true;
        assertTrue(json(send(pipeline(), "GET", "/internal/v1/me/data", null)).get("dmAlerts").isNull());
    }

    @Test void theLoginsCarryNothingButDates() throws IOException {
        JsonNode logins = json(send(pipeline(), "GET", "/internal/v1/me/data", null)).get("logins");
        for (JsonNode login : logins) assertEquals(Set.of("loggedInAt", "lastSeen", "current"), keys(login));
        assertTrue(logins.get(0).get("current").asBoolean());
    }

    @Test void myAlertsTestDmAndData() throws IOException {
        var p = pipeline();
        ApiResponse alerts = send(p, "PUT", "/internal/v1/me/alerts", ALERTS);
        assertEquals(200, alerts.status(), alerts.bodyText());
        assertEquals(Set.of("message", "alerts"), keys(json(alerts)));
        assertEquals("Free-game DMs are on for Major PC launchers. Check your DMs for the confirmation.", json(alerts).get("message").asText());
        assertEquals(List.of("alerts " + USER + " " + "a".repeat(32) + " [MAJOR_PC]"), personal.calls);

        ApiResponse test = send(p, "POST", "/internal/v1/me/alerts/test", null);
        assertEquals(200, test.status());
        assertEquals(DmSettings.TEST_SENT, json(test).get("message").asText());
        personal.test = new DmSettings.Answer(DmSettings.Outcome.DM_CLOSED, "Closed.");
        ApiResponse failed = send(p, "POST", "/internal/v1/me/alerts/test", null);
        assertEquals(422, failed.status());
        assertEquals("refused", json(failed).get("error").asText());
        assertEquals("dm_closed", json(failed).get("reason").asText());

        ApiResponse view = send(p, "GET", "/internal/v1/me/data", null);
        assertEquals(200, view.status());
        assertEquals(Set.of("user", "dmAlerts", "studyTimer", "pastSemesters", "promoPrefs", "sessions", "logins", "kept"), keys(json(view)));
        ApiResponse deleted = send(p, "DELETE", "/internal/v1/me/data", null);
        assertEquals(200, deleted.status());
        assertEquals(Set.of("dmAlerts", "studyTimer", "pastSemesters", "promoPrefs", "sessions", "dmMessages", "renamed", "stillSending"), keys(json(deleted)));
        verify(data).delete(USER);
        verify(data, never()).delete(OTHER_USER);
    }

    @Test void aDeletionThatDidNotFinishIsNeverReportedAsDone() throws Exception {
        pace = Duration.ZERO;
        var p = pipeline();
        doThrow(new UserData.Incomplete("half", null)).doThrow(new UserLane.Busy()).doReturn(new UserData.Deleted(false, false, 0, false, 1, 0, 0, 0)).when(data).delete(USER);
        for (int i = 0; i < 2; i++) {
            ApiResponse half = send(p, "DELETE", "/internal/v1/me/data", null);
            assertEquals(503, half.status());
            assertTrue(json(half).get("message").asText().startsWith("Not everything could be deleted."));
        }
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/data", null).status(), "trying again works");
    }

    /** The session is there when the request comes in, and ended by a deletion before it is the change's turn. */
    @Test void aChangeThatWaitedBehindADeletionWritesNothing() throws Exception {
        pace = Duration.ZERO;
        var ended = new AtomicBoolean();
        when(sessions.find(TOKEN)).thenAnswer(a -> ended.get() ? Optional.empty() : Optional.of(loggedIn(session(USER, WebSessions.hash(TOKEN)))));
        lane = UserLane.of((user, run) -> { ended.set(true); run.run(); }, (user, run) -> run.run());
        var p = pipeline();
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("PUT " + GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}");
        changes.put("PUT /internal/v1/me/alerts", ALERTS);
        changes.put("POST /internal/v1/me/alerts/test", null);
        for (var change : changes.entrySet()) {
            ended.set(false);
            String[] to = change.getKey().split(" ");
            var answer = send(p, to[0], to[1], change.getValue());
            assertEquals(401, answer.status(), change.getKey() + " " + answer.bodyText());
        }
        assertEquals(List.of(), settings.calls);
        assertEquals(List.of(), personal.calls);
    }

    @Test void aChangeDuringADeletionIsRefused() throws Exception {
        pace = Duration.ZERO;
        lane = UserLane.of((user, run) -> { throw new java.util.concurrent.RejectedExecutionException(); }, (user, run) -> run.run());
        var p = pipeline();
        var answer = send(p, "PUT", GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}");
        assertEquals(503, answer.status());
        assertEquals("busy", json(answer).get("error").asText());
        assertEquals(503, send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status());
        assertEquals(List.of(), settings.calls);
        assertEquals(List.of(), personal.calls);
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/data", null).status());
    }

    @Test void theDownloadIsOnlyYourOwn() {
        pace = Duration.ZERO;
        var p = pipeline();
        assertEquals(200, send(p, "GET", "/internal/v1/me/export", null).status());
        assertEquals(400, send(p, "GET", "/internal/v1/me/export?userId=" + OTHER_USER, null).status());
        verify(data, never()).export(eq(OTHER_USER), any());
    }

    @Test void pageCountsAreAddedCountsOnly() {
        var p = pipeline();
        String row = "{\"hour\":\"2026-12-01T12:00:00Z\",\"path\":\"/free-games\",\"views\":3,\"refs\":{\"discord\":2},\"clicks\":1}";
        assertEquals(204, p.handle(TestRequests.signed(clock).method("POST").target("/internal/v1/stats").body("{\"rows\":[" + row + "]}").build()).status());
        var rows = stats.drain();
        assertEquals(1, rows.size());
        assertEquals(3, rows.getFirst().views());
        for (String bad : List.of("{\"rows\":[]}", "{\"rows\":[" + row.replace("/free-games", "https://evil") + "]}",
                "{\"rows\":[" + row.replace("\"views\":3", "\"views\":-1") + "]}", "{\"rows\":[" + row.replace("2026-12-01T12", "2026-12-02T12") + "]}",
                "{\"rows\":[" + row.replace("\"clicks\":1", "\"clicks\":1,\"ip\":\"1.2.3.4\"") + "]}"))
        {
            clock.advance(Duration.ofSeconds(10));
            assertEquals(400, p.handle(TestRequests.signed(clock).method("POST").target("/internal/v1/stats").body(bad).build()).status(), bad);
        }
        assertTrue(stats.drain().isEmpty(), "a refused batch adds nothing");
    }

    @Test void oldPageCountRowsAreDroppedTheRestKeptAndCountsCapped() {
        var p = pipeline();
        String now = "{\"hour\":\"2026-12-01T12:00:00Z\",\"path\":\"/free-games\",\"views\":9223372036854775807,\"refs\":{\"discord\":9223372036854775807},\"clicks\":1}";
        String old = "{\"hour\":\"2026-12-01T08:00:00Z\",\"path\":\"/deals\",\"views\":3,\"refs\":{},\"clicks\":1}";
        assertEquals(204, p.handle(TestRequests.signed(clock).method("POST").target("/internal/v1/stats").body("{\"rows\":[" + now + "," + old + "]}").build()).status(),
                "audit finding 11: a 3-hour-old row doesn't sink the batch");
        clock.advance(Duration.ofSeconds(10));
        assertEquals(204, p.handle(TestRequests.signed(clock).method("POST").target("/internal/v1/stats").body("{\"rows\":[" + now + "]}").build()).status());
        var rows = stats.drain();
        assertEquals(1, rows.size(), "the old row was dropped");
        assertEquals(2 * WebStats.MAX_COUNT, rows.getFirst().views(), "audit finding 10: each count capped, so totals can't overflow");
        assertEquals(2 * WebStats.MAX_COUNT, rows.getFirst().refs().get("discord"));
    }

    // ---- audit findings 4, 5 and 8 ----

    @Test void setUpEverythingAndDeletingYourDataNeedARecentLogin() throws IOException {
        loginAge = Duration.ofMinutes(11);
        var p = pipeline();
        ApiResponse setup = send(p, "POST", GUILD + "/setup-everything", "{\"v\":\"" + V + "\",\"reuseExisting\":true}");
        assertEquals(403, setup.status());
        assertEquals("reauth", json(setup).get("error").asText());
        assertEquals("reauth", json(send(p, "DELETE", "/internal/v1/me/data", null)).get("error").asText());
        assertTrue(settings.calls.isEmpty());
        verify(data, never()).delete(any());
        assertEquals(200, send(p, "PUT", GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}").status(),
                "everyday changes don't ask for a new login");
        loginAge = Duration.ofMinutes(9);
        assertEquals(200, send(p, "POST", GUILD + "/setup-everything", "{\"v\":\"" + V + "\",\"reuseExisting\":true}").status());
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/data", null).status());
    }

    @Test void anotherAdminUsingUpTheServerBucketIsNoStrikeAgainstYou() {
        pace = Duration.ZERO;
        var p = pipeline();
        for (int i = 0; i < RateLimiter.Limit.GUILD_WRITE.burst; i++) limiter.take(RateLimiter.Limit.GUILD_WRITE, OWNED);
        for (int i = 0; i < RateLimiter.STRIKES + 5; i++) {
            clock.advance(Duration.ofSeconds(3));        // the user's own bucket never runs out
            while (limiter.take(RateLimiter.Limit.GUILD_WRITE, OWNED).allowed()) { }   // someone else keeps the server's empty
            assertEquals(429, send(p, "PUT", GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}").status());
        }
        assertEquals(0, limiter.writeBlocked(USER), "no hour-long block for the shared bucket");
    }

    @Test void discordFailingPartwayIs503WithWhatWasMadeAndGivesTheSetupTokenBack() throws IOException {
        pace = Duration.ZERO;
        var p = pipeline();
        settings.next = new WebSettings.DiscordFailed("Discord stopped answering partway. Created so far: #free-games; no settings were changed.",
                Optional.of(snapshot()));
        String body = "{\"v\":\"" + V + "\",\"reuseExisting\":true}";
        ApiResponse failed = send(p, "POST", GUILD + "/setup-everything", body);
        assertEquals(503, failed.status());
        var j = json(failed);
        assertEquals("discord_unavailable", j.get("error").asText());
        assertTrue(j.get("message").asText().contains("#free-games"));
        assertEquals(V, j.get("guild").get("v").asText(), "the settings now come back");
        assertNotNull(failed.headerValue("Retry-After"));
        settings.next = new WebSettings.Done("Set up.", snapshot());
        assertEquals(200, send(p, "POST", GUILD + "/setup-everything", body).status(), "the 10-minute token came back");
    }

    // ---- strict bodies ----

    @Test void malformedBodiesAre400sWithNoServiceCall() {
        String s = SECTION;
        var p = pipeline();
        for (String bad : List.of(
                s.replace("\"channelId\":\"" + CHANNEL + "\"", "\"channelId\":\"12345\""),          // not a snowflake
                s.replace("\"channelId\":\"" + CHANNEL + "\"", "\"channelId\":\"" + CHANNEL + "12345\""), // 23 digits
                s.replace("\"roleId\":\"" + ROLE + "\"", "\"roleId\":\"@everyone\""),
                s.replace("[\"epic\",\"steam\"]", "[\"epic\",\"playstation\"]"),                        // another section's launcher
                s.replace("[\"epic\",\"steam\"]", "[\"epic\",\"epic\"]"),
                s.replace("[\"epic\",\"steam\"]", "[\"nope\"]"),
                s.replace("[\"epic\",\"steam\"]", "[]"),
                s.replace("\"reminderHours\":6", "\"reminderHours\":12"),                               // not a form choice
                s.replace("\"reminderHours\":6", "\"reminderHours\":0"),                                // ping without a reminder
                s.replace("\"reminderHours\":6", "\"reminderHours\":\"6\""),                            // no coercion
                s.replace("\"keepLauncherPings\":false", "\"keepLauncherPings\":true"),                 // keep with a role
                s.replace("\"postCurrent\":\"auto\"", "\"postCurrent\":\"always\""),
                s.replace("\"v\":\"" + V + "\"", "\"v\":\"zz\""),
                s.replace(",\"postCurrent\":\"auto\"", ""),                                             // missing field
                s.replace("}", ",\"admin\":true}"),                                                     // unknown field
                "[]", "{}", "not json"))
            assertEquals(400, send(p, "PUT", GUILD + "/free-games/major-pc", bad).status(), bad);
        for (String bad : List.of(DEALS.replace("posts", "Posts"), DEALS.replace("24}", "48}"), DEALS.replace("[\"steam\"]", "[\"steam\",\"bogus\"]"),
                DEALS.replace("[\"steam\"]", "[\" STEAM \"]")))
            assertEquals(400, send(p, "PUT", GUILD + "/deals-board", bad).status(), bad);
        assertEquals(400, send(p, "PUT", GUILD + "/channel-pings", "{\"v\":\"" + V + "\",\"launcher\":\"nope\",\"roleId\":null}").status());
        assertEquals(400, send(p, "POST", GUILD + "/setup-everything", "{\"v\":\"" + V + "\"}").status(), "reuseExisting is required");
        assertEquals(400, send(p, "PUT", "/internal/v1/me/alerts", "{\"v\":\"" + "a".repeat(32) + "\",\"sections\":[\"major-pc\",\"major-pc\"]}").status());
        assertEquals(400, send(p, "POST", "/internal/v1/me/alerts/test", "{\"to\":\"" + OTHER_USER + "\"}").status(), "the test DM goes only to you");
        assertEquals(400, send(p, "DELETE", "/internal/v1/me/data", "{\"userId\":\"" + OTHER_USER + "\"}").status(), "only your own data");
        assertEquals(404, send(p, "PUT", GUILD + "/free-games/everything", SECTION).status(), "unknown section");
        assertTrue(settings.calls.isEmpty());
        assertTrue(personal.calls.isEmpty());
    }

    // ---- refusals ----

    @Test void noManageServerOrSomeoneElsesServerRunsNothing() throws IOException {
        var p = pipeline();
        for (String[] w : serverWrites()) {
            assertEquals(403, send(p, w[0], w[1].replace(OWNED, NO_MANAGE), w[2]).status(), "no Manage Server: " + w[1]);
            assertEquals(403, send(p, w[0], w[1].replace(OWNED, STRANGER), w[2]).status(), "not my server: " + w[1]);
            assertEquals(403, send(p, w[0], w[1], w[2], OTHER_TOKEN).status(), "someone else's: " + w[1]);
            assertEquals(404, send(p, w[0], w[1].replace(OWNED, NOT_ADDED), w[2]).status(), "the bot isn't there: " + w[1]);
        }
        assertTrue(settings.calls.isEmpty());
    }

    @Test void aStaleVersionIs409WithTheFreshSettings() throws IOException {
        settings.next = new WebSettings.Conflict(snapshot());
        ApiResponse r = send(pipeline(), "PUT", GUILD + "/free-games/major-pc", SECTION);
        assertEquals(409, r.status());
        JsonNode body = json(r);
        assertEquals(Set.of("error", "message", "guild"), keys(body));
        assertEquals("conflict", body.get("error").asText());
        assertEquals(V, body.get("guild").get("v").asText());
    }

    @Test void aDiscordRuleRefusalIs422WithTheSharedReason() throws IOException {
        String reason = "I need View Channel, Send Messages and Embed Links in #announcements.";
        settings.next = new WebSettings.Refused(reason);
        ApiResponse r = send(pipeline(), "PUT", GUILD + "/free-games/major-pc", SECTION);
        assertEquals(422, r.status());
        assertEquals("refused", json(r).get("error").asText());
        assertEquals(reason, json(r).get("message").asText());
        settings.next = new WebSettings.Unavailable("Another change to this server is still running. Try again in a few seconds.");
        assertEquals(503, send(pipeline(), "PUT", GUILD + "/free-games/major-pc", SECTION).status());
    }

    @Test void theKillSwitchRefusesEveryChangeButNotReadsOrLogout() throws IOException {
        writesOn.set(false);
        var p = pipeline();
        for (String[] w : serverWrites()) {
            ApiResponse r = send(p, w[0], w[1], w[2]);
            assertEquals(503, r.status(), w[1]);
            assertEquals("writes_off", json(r).get("error").asText());
        }
        assertEquals(503, send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status());
        assertEquals(503, send(p, "POST", "/internal/v1/me/alerts/test", null).status());
        assertTrue(settings.calls.isEmpty());
        assertTrue(personal.calls.isEmpty());
        assertTrue(claimedNonces.isEmpty(), "a refused write stores no nonce");
        assertEquals(200, send(p, "DELETE", "/internal/v1/me/data", null).status(), "deleting your own data is never paused");
        assertEquals(200, send(p, "GET", GUILD, null).status(), "reads still work");
        assertEquals(204, send(p, "DELETE", "/internal/v1/session", null).status(), "logging out still works");
    }

    // ---- buckets (section 10.2) ----

    @Test void userWriteIsPerUser() {
        pace = Duration.ZERO;
        var p = pipeline();
        int ok = 0;
        for (int i = 0; i < RateLimiter.Limit.USER_WRITE.burst + 3; i++)
            if (send(p, "PUT", "/internal/v1/me/alerts", ALERTS).status() == 200) ok++;
        assertEquals(RateLimiter.Limit.USER_WRITE.burst, ok);
        assertEquals(200, send(p, "PUT", "/internal/v1/me/alerts", ALERTS, OTHER_TOKEN).status());
    }

    @Test void guildWriteIsPerServer() {
        pace = Duration.ZERO;
        var p = pipeline();
        int ok = 0;
        // Two users share one server's bucket; spaced so neither user's own bucket runs out first.
        for (int i = 0; i < RateLimiter.Limit.GUILD_WRITE.burst + 3; i++) {
            clock.advance(Duration.ofSeconds(3));
            if (send(p, "PUT", GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}").status() == 200) ok++;
        }
        // 13 requests 3 s apart refill one token every 2 s, so the server bucket never runs dry this slowly: burst first.
        assertEquals(RateLimiter.Limit.GUILD_WRITE.burst + 3, ok);
        // Then two managers at once: 20 user tokens between them, but the server bucket holds 10.
        reads.discord.members.put(OWNED + "|" + OTHER_USER, DiscordView.MemberCheck.MANAGER);
        clock.advance(Duration.ofMinutes(1));
        ok = 0;
        for (int i = 0; i < 10; i++)
            for (String token : List.of(TOKEN, OTHER_TOKEN))
                if (send(p, "PUT", GUILD + "/role-picker", "{\"v\":\"" + V + "\",\"channelId\":\"" + CHANNEL + "\"}", token).status() == 200) ok++;
        assertEquals(RateLimiter.Limit.GUILD_WRITE.burst, ok, "the server's bucket caps both managers together");
    }

    @Test void setUpEverythingOncePerServerPer10MinutesAndARefusalCostsNothing() {
        pace = Duration.ZERO;
        var p = pipeline();
        String body = "{\"v\":\"" + V + "\",\"reuseExisting\":false}";
        settings.next = new WebSettings.Refused("I need Manage Roles and Manage Channels in Server Settings â Roles to set this up.");
        assertEquals(422, send(p, "POST", GUILD + "/setup-everything", body).status());
        settings.next = new WebSettings.Done("Set up.", snapshot());
        assertEquals(200, send(p, "POST", GUILD + "/setup-everything", body).status(), "the refusal gave its token back");
        ApiResponse again = send(p, "POST", GUILD + "/setup-everything", body);
        assertEquals(429, again.status());
        assertTrue(Long.parseLong(again.headerValue("Retry-After")) > 500);
        clock.advance(Duration.ofMinutes(10));
        assertEquals(200, send(p, "POST", GUILD + "/setup-everything", body).status());
        assertEquals(3, settings.calls.size());
    }

    @Test void testDmThreeAnHour() {
        pace = Duration.ZERO;
        var p = pipeline();
        int ok = 0;
        for (int i = 0; i < 5; i++) if (send(p, "POST", "/internal/v1/me/alerts/test", null).status() == 200) ok++;
        assertEquals(RateLimiter.Limit.TEST_DM.burst, ok);
        assertEquals(3, personal.calls.size());
        clock.advance(Duration.ofMinutes(21));
        assertEquals(200, send(p, "POST", "/internal/v1/me/alerts/test", null).status(), "one refilled after 20 minutes");
    }

    @Test void trippingWriteLimitsBlocksTheUsersWritesForAnHour() {
        pace = Duration.ZERO;
        var p = pipeline();
        for (int i = 0; i < RateLimiter.Limit.USER_WRITE.burst + RateLimiter.STRIKES + 1; i++)
            send(p, "PUT", "/internal/v1/me/alerts", ALERTS);
        clock.advance(Duration.ofMinutes(5));
        ApiResponse blocked = send(p, "PUT", "/internal/v1/me/alerts", ALERTS);
        assertEquals(429, blocked.status(), "tokens refilled, but the user is blocked");
        assertTrue(Long.parseLong(blocked.headerValue("Retry-After")) > 3000);
        assertEquals(200, send(p, "GET", "/internal/v1/session", null).status(), "reads are not blocked");
    }

    // ---- replay ----

    @Test void aReplayedWriteIsRefusedEvenAfterARestart() {
        var request = TestRequests.signed(clock).method("PUT").target(GUILD + "/free-games/major-pc").session(TOKEN).body(SECTION);
        assertEquals(200, pipeline().handle(request.build()).status());
        assertEquals(401, pipeline().handle(request.build()).status(), "a restarted bot still refuses it");
        assertEquals(1, settings.calls.size());
    }

    // ---- logs ----

    @Test void logsHoldNoSecrets() {
        pace = Duration.ZERO;
        var logger = (Logger) LoggerFactory.getLogger(BunnyLog.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        var out = new java.io.ByteArrayOutputStream();
        var stdout = System.out;
        System.setOut(new java.io.PrintStream(out, true, java.nio.charset.StandardCharsets.UTF_8));
        try {
            var p = pipeline();
            for (int i = 0; i < 40; i++) send(p, "PUT", "/internal/v1/me/alerts", ALERTS);
            send(p, "PUT", GUILD + "/free-games/major-pc", SECTION, "C".repeat(43));
            var request = TestRequests.signed(clock).method("PUT").target(GUILD + "/free-games/major-pc").session(OTHER_TOKEN).body(SECTION);
            p.handle(request.build());
            p.handle(request.build());
        } finally {
            System.setOut(stdout);
            logger.detachAppender(appender);
            appender.stop();
        }
        List<String> lines = new ArrayList<>(List.of(out.toString(java.nio.charset.StandardCharsets.UTF_8).split("\\R")));
        appender.list.forEach(e -> lines.add(e.getFormattedMessage()));
        assertTrue(lines.stream().anyMatch(l -> l.contains("writes blocked")), "the write block was logged: " + lines);
        assertTrue(lines.stream().anyMatch(l -> l.contains("replayed")), "the replay was logged: " + lines);
        for (String line : lines) {
            for (String secret : List.of(TOKEN, OTHER_TOKEN, WebSessions.hash(TOKEN), "C".repeat(43), V, "x-bunny", "X-Bunny"))
                assertFalse(line.contains(secret), line);
        }
    }

    // ---- contract ----

    @Test void everyWriteResponseMatchesItsFixture() throws IOException {
        var p = pipeline();
        reads.check("write-result.json", send(p, "PUT", GUILD + "/free-games/major-pc", SECTION), 200);
        settings.next = new WebSettings.Conflict(snapshot());
        reads.check("error-conflict.json", send(p, "PUT", GUILD + "/free-games/major-pc", SECTION), 409);
        settings.next = new WebSettings.Refused("I need View Channel, Send Messages and Embed Links in #announcements.");
        reads.check("error-refused.json", send(p, "PUT", GUILD + "/free-games/major-pc", SECTION), 422);
        reads.check("me-alerts-write.json", send(p, "PUT", "/internal/v1/me/alerts", ALERTS), 200);
        personal.alerts = new DmSettings.Answer(DmSettings.Outcome.CONFLICT, "Changed.");
        reads.check("error-alerts-conflict.json", send(p, "PUT", "/internal/v1/me/alerts", ALERTS), 409);
        personal.alerts = DmSettings.answer(org.bunnys.bunnynexus.freebies.FreebieDmService.Subscribed.DM_CLOSED, Set.of());
        reads.check("error-alerts-refused.json", send(p, "PUT", "/internal/v1/me/alerts", ALERTS), 422);
        var on = personal.status;
        personal.off = Optional.of(new DmSettings.TurnedOff("DMs are off. One message already being sent may still arrive.", 1));
        reads.check("me-alerts-turned-off.json", send(p, "DELETE", "/internal/v1/me/alerts", null), 200);
        personal.status = on;
        reads.check("me-alerts-test.json", send(p, "POST", "/internal/v1/me/alerts/test", null), 200);
        reads.check("me-data.json", send(p, "GET", "/internal/v1/me/data", null), 200);
        reads.check("me-export.json", send(p, "GET", "/internal/v1/me/export", null), 200);
        reads.check("me-data-deleted.json", send(p, "DELETE", "/internal/v1/me/data", null), 200);
        settings.next = new WebSettings.DiscordFailed("Discord stopped answering partway. Created so far: #free-games, @Free Games: Major PC; "
                + "no settings were changed. Try again in a moment: what exists now is reused.", Optional.of(snapshot()));
        reads.check("error-discord-partial.json", send(p, "POST", GUILD + "/deals-board/auto-setup", "{\"v\":\"" + V + "\"}"), 503);
        loginAge = Duration.ofMinutes(30);
        reads.check("error-reauth.json", send(p, "DELETE", "/internal/v1/me/data", null), 403);
        writesOn.set(false);
        reads.check("error-writes-off.json", send(p, "DELETE", GUILD + "/deals-board", "{\"v\":\"" + V + "\"}"), 503);
        // Answered by the pipeline itself (audit findings 2 and 3); their shapes are fixed here.
        reads.check("error-unavailable.json", ApiErrors.unavailable(), 503);
        reads.check("error-still-saving.json", ApiErrors.stillSaving(), 503);
    }
}
