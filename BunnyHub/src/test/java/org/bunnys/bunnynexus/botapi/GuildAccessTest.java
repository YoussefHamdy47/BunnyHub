package org.bunnys.bunnynexus.botapi;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.bunnys.handler.BunnyHub;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Section 7.3: every {@link GuildAccess} path, and the live member check's cache and REST bucket. */
class GuildAccessTest {
    static final String GUILD = "100000000000000001", USER = "300000000000000001";
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));

    static WebSessions.Session session(String... guilds) {
        return new WebSessions.Session("h".repeat(64), USER, "Bunny", Optional.empty(),
                Arrays.stream(guilds).map(g -> new WebSessions.GuildRef(g, "S", Optional.empty(), false)).toList(),
                Instant.EPOCH, Instant.EPOCH, Instant.MAX, Instant.EPOCH);
    }

    static final class Fake implements DiscordView {
        DiscordView.MemberCheck answer = MemberCheck.MANAGER;
        boolean botThere = true;
        final AtomicInteger calls = new AtomicInteger();
        @Override public boolean connected() { return true; }
        @Override public int serverCount() { return 1; }
        @Override public Optional<GuildInfo> guild(String id) { return botThere ? Optional.of(new GuildInfo(id, "S", Optional.empty())) : Optional.empty(); }
        @Override public MemberCheck member(String g, String u) { calls.incrementAndGet(); return answer; }
    }

    static int status(GuildAccess.Result r) { return r instanceof GuildAccess.Denied(ApiResponse response) ? response.status() : 200; }

    @Test void everyPath() {
        var fake = new Fake();
        var access = new GuildAccess(fake, clock);
        assertEquals(403, status(access.check(session(), GUILD)), "not in the login list");
        assertEquals(0, fake.calls.get());
        assertEquals(200, status(access.check(session(GUILD), GUILD)), "Manage Server");
        fake.answer = DiscordView.MemberCheck.BUSY;
        assertEquals(503, status(access.check(session(GUILD), GUILD)), "the REST bucket is empty: busy, nothing cached");
        fake.answer = DiscordView.MemberCheck.UNAVAILABLE;
        var unavailable = access.check(session(GUILD), GUILD);
        assertEquals(503, status(unavailable));
        assertTrue(((GuildAccess.Denied) unavailable).response().bodyText().contains("discord_unavailable"));
        fake.botThere = false;
        assertEquals(404, status(access.check(session(GUILD), GUILD)), "the bot isn't in the server: offer to add it");
    }

    @Test void aRefusalIsNotTrustedFromTheListAgainFor60Seconds() {
        for (var refusal : List.of(DiscordView.MemberCheck.NOT_MANAGER, DiscordView.MemberCheck.NOT_MEMBER)) {
            var fake = new Fake();
            var access = new GuildAccess(fake, clock);
            fake.answer = refusal;
            assertEquals(403, status(access.check(session(GUILD), GUILD)), refusal.name());
            fake.answer = DiscordView.MemberCheck.MANAGER;
            int calls = fake.calls.get();
            assertEquals(403, status(access.check(session(GUILD), GUILD)), "still refused, without asking Discord");
            assertEquals(calls, fake.calls.get());
            clock.advance(GuildAccess.DISTRUST_FOR);
            assertEquals(200, status(access.check(session(GUILD), GUILD)), "after 60 s it is checked again");
        }
    }

    // ---- the live check over JDA ----

    @SuppressWarnings("unchecked")
    static Guild guildWith(Member member) {
        Guild guild = mock(Guild.class);
        when(guild.getId()).thenReturn(GUILD);
        CacheRestAction<Member> action = mock(CacheRestAction.class, RETURNS_SELF);
        when(action.submit()).thenAnswer(a -> java.util.concurrent.CompletableFuture.completedFuture(member));
        when(guild.retrieveMemberById(anyString())).thenReturn(action);
        return guild;
    }

    static BunnyHub client(Guild guild) {
        BunnyHub client = mock(BunnyHub.class);
        JDA jda = mock(JDA.class);
        when(client.getJDA()).thenReturn(jda);
        when(jda.getGuildById(GUILD)).thenReturn(guild);
        return client;
    }

    @Test void theMemberCheckUsesManageServerAndIsCached60Seconds() {
        Member member = mock(Member.class);
        when(member.hasPermission(Permission.MANAGE_SERVER)).thenReturn(true);
        Guild guild = guildWith(member);
        var view = DiscordView.of(client(guild), new RateLimiter(clock), clock);
        assertEquals(DiscordView.MemberCheck.MANAGER, view.member(GUILD, USER));
        assertEquals(DiscordView.MemberCheck.MANAGER, view.member(GUILD, USER));
        verify(guild, times(1)).retrieveMemberById(USER);
        when(member.hasPermission(Permission.MANAGE_SERVER)).thenReturn(false);
        assertEquals(DiscordView.MemberCheck.NOT_MANAGER, view.member(GUILD, "300000000000000002"));
    }

    @Test void theRestBucketAllowsTenAtOnceThenFivePerSecond() {
        Member member = mock(Member.class);
        Guild guild = guildWith(member);
        var view = DiscordView.of(client(guild), new RateLimiter(clock), clock);
        int asked = 0;
        for (int i = 0; i < 15; i++) if (view.member(GUILD, "30000000000000001" + i) != DiscordView.MemberCheck.BUSY) asked++;
        assertEquals(RateLimiter.Limit.DISCORD_REST.burst, asked);
        clock.advance(Duration.ofSeconds(1));
        asked = 0;
        for (int i = 0; i < 15; i++) if (view.member(GUILD, "30000000000000002" + i) != DiscordView.MemberCheck.BUSY) asked++;
        assertEquals(RateLimiter.Limit.DISCORD_REST.amount, asked);
    }

    @Test void atMostFourLookupsRunAtOnce() throws Exception {
        Member member = mock(Member.class);
        CountDownLatch entered = new CountDownLatch(DiscordView.REST_IN_FLIGHT);
        CountDownLatch rejected = new CountDownLatch(8 - DiscordView.REST_IN_FLIGHT);
        Queue<CompletableFuture<Member>> calls = new ConcurrentLinkedQueue<>();
        Guild guild = mock(Guild.class);
        when(guild.getId()).thenReturn(GUILD);
        @SuppressWarnings("unchecked") CacheRestAction<Member> action = mock(CacheRestAction.class, RETURNS_SELF);
        // Keep requests in flight without depending on the common pool's CPU-dependent worker count.
        when(action.submit()).thenAnswer(a -> {
            var call = new CompletableFuture<Member>();
            calls.add(call);
            entered.countDown();
            return call;
        });
        when(guild.retrieveMemberById(anyString())).thenReturn(action);
        var view = DiscordView.of(client(guild), new RateLimiter(clock), clock);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<DiscordView.MemberCheck>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                String user = "30000000000000003" + i;
                results.add(pool.submit(() -> {
                    var result = view.member(GUILD, user);
                    if (result == DiscordView.MemberCheck.BUSY) rejected.countDown();
                    return result;
                }));
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS), "four requests entered");
            assertTrue(rejected.await(500, TimeUnit.MILLISECONDS), "the other four were refused while requests stayed in flight");
            assertEquals(DiscordView.REST_IN_FLIGHT, calls.size());
            calls.forEach(call -> call.complete(member));
            int busy = 0;
            for (var f : results) if (f.get(5, TimeUnit.SECONDS) == DiscordView.MemberCheck.BUSY) busy++;
            assertEquals(8 - DiscordView.REST_IN_FLIGHT, busy);
        } finally {
            calls.forEach(call -> call.complete(member));
            pool.shutdownNow();
        }
    }

    /** A lookup already on the wire is cut off after 3 s and cancelled (JDA's own timeout() only bounds its queue). */
    @Test void aSlowLookupIsCancelledAfterThreeSeconds() {
        Guild guild = mock(Guild.class);
        when(guild.getId()).thenReturn(GUILD);
        @SuppressWarnings("unchecked") CacheRestAction<Member> action = mock(CacheRestAction.class, RETURNS_SELF);
        var never = new java.util.concurrent.CompletableFuture<Member>();
        when(action.submit()).thenReturn(never);
        when(guild.retrieveMemberById(anyString())).thenReturn(action);
        var view = DiscordView.of(client(guild), new RateLimiter(clock), clock);
        long started = System.nanoTime();
        assertEquals(DiscordView.MemberCheck.UNAVAILABLE, view.member(GUILD, USER));
        long ms = (System.nanoTime() - started) / 1_000_000;
        assertTrue(ms >= 2_900 && ms < 4_000, "gave up after " + ms + " ms");
        assertTrue(never.isCancelled(), "the call was cancelled");
    }
}
