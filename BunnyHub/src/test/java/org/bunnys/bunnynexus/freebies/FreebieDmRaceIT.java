package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoDatabase;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.dv8tion.jda.api.audio.AudioModuleConfig;
import net.dv8tion.jda.api.requests.RestConfig;
import net.dv8tion.jda.internal.JDAImpl;
import net.dv8tion.jda.internal.utils.config.*;
import org.bson.Document;
import org.bunnys.bunnynexus.accounts.UserData;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.bunnys.bunnynexus.freebies.FreebieDmService.Subscribed;
import org.bunnys.bunnynexus.settings.PersonalSettings;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Turn Off against a DM at every stage, with the real worker, service, gate, repository (a real replica set) and the
 * real JDA: its queue, rate limiter and retries talk to a small Discord on this computer. Nothing here reaches Discord.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebieDmRaceIT {
    static final String USER = "400000000000000001";
    static final Set<FreebieSection> PC = EnumSet.of(FreebieSection.MAJOR_PC), MOBILE = EnumSet.of(FreebieSection.MOBILE);
    final Instant end = Instant.parse("2026-10-03T01:59:00Z"), now = end.minus(Duration.ofDays(2));
    final FreebieConfig config = new FreebieConfig("100000000000000099", "100000000000000099", Set.of("333644367539470337"), 10, 90, 10);

    LocalReplicaSet replica;
    MongoDatabase db;
    FreebieRepository repository;
    Discord discord;
    final List<Process> processes = new ArrayList<>();
    volatile Instant time;
    final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return time; }
    };
    int ids;

    @BeforeAll void startReplica() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stopReplica() { if (replica != null) replica.close(); }

    @BeforeEach void fresh() throws Exception {
        db = replica.client.getDatabase("dm_race_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new FreebieRepository(db); repository.installIndexes();
        discord = new Discord();
        time = now;
    }
    @AfterEach void close() { processes.forEach(Process::close); processes.clear(); discord.close(); }

    // ------------------------------------------------------------------ a small Discord

    record Reply(int status, String body, Map<String, String> headers) {
        static Reply ok() { return new Reply(200, null, Map.of()); }
        static Reply error(int status, int code) { return new Reply(status, "{\"code\":" + code + ",\"message\":\"no\"}", Map.of()); }
        static Reply rateLimited(double seconds) {
            return new Reply(429, "{\"message\":\"slow\",\"retry_after\":" + seconds + ",\"global\":false}",
                    Map.of("Retry-After", String.valueOf((int) Math.ceil(seconds)), "X-RateLimit-Reset-After", String.valueOf(seconds),
                            "X-RateLimit-Limit", "5", "X-RateLimit-Remaining", "0", "X-RateLimit-Bucket", "dm", "X-RateLimit-Scope", "user", "Via", "1.1 google"));
        }
    }

    static final class Discord implements AutoCloseable {
        final HttpServer server;
        final ExecutorService threads = Executors.newCachedThreadPool();
        /** Every message request that reached Discord: the recipient. */
        final List<String> posts = Collections.synchronizedList(new ArrayList<>());
        final List<String> nonces = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger opened = new AtomicInteger();
        volatile Callable<Reply> message = Reply::ok, open = Reply::ok;

        Discord() throws Exception {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(threads);
            server.createContext("/", this::handle);
            server.start();
        }
        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/"; }

        private void handle(HttpExchange e) {
            try {
                String body = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), path = e.getRequestURI().getPath();
                Reply reply;
                String good;
                if (path.endsWith("/users/@me/channels")) {
                    opened.incrementAndGet();
                    String user = Document.parse(body).get("recipient_id").toString();
                    reply = open.call();
                    good = "{\"id\":\"9" + user.substring(1) + "\",\"type\":1,\"recipients\":[" + user(user) + "]}";
                } else if (e.getRequestMethod().equals("POST")) {
                    String channel = path.replaceAll(".*/channels/(\\d+)/messages", "$1");
                    var sent = Document.parse(body);
                    nonces.add(sent.get("nonce") + " " + sent.get("enforce_nonce"));
                    posts.add("4" + channel.substring(1));
                    reply = message.call();
                    good = "{\"id\":\"900000000000000001\",\"channel_id\":\"" + channel + "\",\"author\":" + user("500000000000000001")
                            + ",\"content\":\"\",\"timestamp\":\"2026-10-01T00:00:00+00:00\",\"edited_timestamp\":null,\"tts\":false,\"mention_everyone\":false,"
                            + "\"mentions\":[],\"mention_roles\":[],\"attachments\":[],\"embeds\":[],\"pinned\":false,\"type\":0,\"flags\":0}";
                } else { reply = Reply.ok(); good = "[]"; } // The DM's history: empty.
                byte[] out = (reply.body() == null ? good : reply.body()).getBytes(StandardCharsets.UTF_8);
                e.getResponseHeaders().set("Content-Type", "application/json");
                reply.headers().forEach((k, v) -> e.getResponseHeaders().set(k, v));
                e.sendResponseHeaders(reply.status(), out.length);
                e.getResponseBody().write(out);
            } catch (Exception closed) { /* The test ended while it waited. */ }
            finally { e.close(); }
        }
        static String user(String id) { return "{\"id\":\"" + id + "\",\"username\":\"u\",\"discriminator\":\"0\",\"avatar\":null}"; }
        int to(String user) { synchronized (posts) { return Collections.frequency(posts, user); } }
        @Override public void close() { server.stop(0); threads.shutdownNow(); }
    }

    // ------------------------------------------------------------------ one bot process

    final class Process implements AutoCloseable {
        final FreebieDmGate gate = new FreebieDmGate();
        final ExecutorService sending = Executors.newSingleThreadExecutor();
        final ScheduledExecutorService timer = Executors.newScheduledThreadPool(2);
        final ExecutorService pool = Executors.newCachedThreadPool();
        final JDAImpl jda;
        final FreebieRepository mine = new FreebieRepository(db);
        volatile boolean on = true;
        final FreebieDmWorker worker = new FreebieDmWorker(mine, gate, () -> on, sending, clock);
        final AtomicInteger shared = new AtomicInteger(), background = new AtomicInteger();

        private ThreadingConfig threads() {
            var t = new ThreadingConfig();
            t.setRateLimitScheduler(timer, true);
            t.setRateLimitElastic(pool, true);
            t.setCallbackPool(pool, true);
            return t;
        }

        Process() {
            jda = new JDAImpl(new AuthorizationConfig("not.a.token"), SessionConfig.getDefault(), threads(), MetaConfig.getDefault(),
                    new RestConfig().setBaseUrl(discord.url()), new AudioModuleConfig());
            jda.initRequester();
            jda.setSelfUser(new net.dv8tion.jda.internal.entities.SelfUserImpl(500000000000000001L, jda));
            mine.refreshSendingPaused();
            processes.add(this);
        }
        FreebieDmService dms(Duration settle) { return new FreebieDmService(config, mine, gate, clock, () -> {}, settle, () -> on); }
        FreebieDmService dms() { return dms(Duration.ofMillis(300)); }
        Subscribed on(String version, Set<FreebieSection> sections) {
            return dms().subscribe(USER, version, sections, (data, ticket) -> FreebieDmDelivery.send(jda, USER, data, ticket));
        }
        void tick() { sending.execute(() -> worker.tick(jda, shared, background)); }
        void idle() { settled(); await("idle", () -> shared.get() == 0); settled(); }
        void settled() { try { sending.submit(() -> {}).get(20, TimeUnit.SECONDS); } catch (Exception e) { fail(e); } }
        @Override public void close() { worker.close(); jda.getRequester().stop(true, () -> {}); timer.shutdownNow(); pool.shutdownNow(); sending.shutdownNow(); }
    }

    static void await(String what, BooleanSupplier done) {
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > until) fail("never: " + what);
            pause(5);
        }
    }
    static void pause(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IllegalStateException(e); } }

    void subscribed(Process p) {
        assertEquals(Subscribed.SUBSCRIBED, DmTests.subscribe(p.dms(), USER, PC, m -> true));
        time = time.plusSeconds(1);
    }
    /** A game DM of this person, queued. */
    String queued() {
        String id = String.valueOf(++ids);
        repository.recordSeen(FreebieRepositoryIT.candidate(id, "PC, Steam"), now.minus(Duration.ofDays(1)));
        String offer = FreebieOffer.idFor(id);
        db.getCollection(FreebieRepository.OFFERS).updateOne(eq("_id", offer), combine(set("state", "APPROVED"),
                set("decidedBy", "333644367539470337"), set("fanoutDone", true), set("updatedAt", Date.from(now))));
        assertEquals(1, repository.dmJobs().plan(offer, repository.dmSubscribers().following(FreebieSection.MAJOR_PC), time));
        return offer;
    }
    org.bson.conversions.Bson job(String offer) { return eq("_id", FreebieDm.jobId(offer, USER)); }
    com.mongodb.client.MongoCollection<Document> jobs() { return db.getCollection(FreebieDmJobs.COLLECTION); }
    String state(String offer) { return jobs().find(job(offer)).first().getString("state"); }
    long rows() { return db.getCollection(FreebieDmSubscribers.COLLECTION).countDocuments(eq("_id", USER)); }
    /** Replies once the test lets it. */
    static Callable<Reply> held(CountDownLatch until, Reply reply) { return () -> { until.await(20, TimeUnit.SECONDS); return reply; }; }
    /** The first attempt is rate-limited, later ones would go through. */
    void firstIsRateLimited() { discord.message = () -> discord.posts.size() == 1 ? Reply.rateLimited(1) : Reply.ok(); }
    void limited(Process p) { p.tick(); await("limited", () -> discord.to(USER) == 1); pause(100); }

    // ------------------------------------------------------------------ Turn Off against a game DM

    @Test void aDmIsSentWhenNobodyTurnsOff() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        p.tick(); await("sent", () -> state(offer).equals("SENT")); p.idle();
        assertEquals(1, discord.to(USER));
        assertEquals(0, p.gate.people(), "no ticket is left behind");
    }

    @Test void aRateLimitedDmIsSentAfterTheWaitWhenNobodyTurnsOff() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        firstIsRateLimited(); limited(p);
        await("sent", () -> state(offer).equals("SENT"));
        assertEquals(2, discord.to(USER));
    }

    @Test void beingPrepared() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        var go = new CountDownLatch(1);
        discord.open = held(go, Reply.ok());
        p.tick(); await("opening", () -> discord.opened.get() == 1);
        assertEquals(new FreebieDmService.Off(true, 0), p.dms().turnOff(USER));
        go.countDown(); p.idle();
        assertEquals(0, discord.to(USER));
        assertEquals("CANCELLED", state(offer));
    }

    @Test void stillInTheBotsQueue() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        assertEquals(0, p.dms().turnOff(USER).stillSending());
        p.tick(); p.idle();
        assertEquals(0, discord.posts.size());
        assertEquals("CANCELLED", state(offer));
    }

    @Test void waitingBehindAnotherDmInJda() {
        var p = new Process(); subscribed(p);
        String first = queued(), second = queued();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        p.tick(); await("one is out", () -> discord.to(USER) == 1);
        await("both submitted", () -> jobs().countDocuments(exists("submittedAt")) == 2);
        pause(100);
        assertTrue(p.dms().turnOff(USER).stillSending() >= 1);
        go.countDown(); p.idle();
        assertEquals(1, discord.to(USER), "the one JDA held back never leaves");
        assertEquals(Set.of("SENT", "CANCELLED"), new HashSet<>(List.of(state(first), state(second))));
        assertEquals(0, p.dms().turnOff(USER).stillSending());
    }

    @Test void waitingOutARateLimit() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        firstIsRateLimited(); limited(p);
        p.dms().turnOff(USER);
        p.idle(); pause(1500);
        assertEquals(1, discord.to(USER), "no attempt after the wait");
        assertEquals("CANCELLED", state(offer));
    }

    @Test void betweenJdasRetriesOfAServerError() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        discord.message = () -> Reply.error(502, 0);
        p.tick(); await("tried", () -> discord.to(USER) >= 1);
        p.dms().turnOff(USER);
        int before = discord.to(USER);
        p.idle(); pause(1500);
        assertEquals(before, discord.to(USER));
        assertNotEquals("SENDING", state(offer));
    }

    @Test void waitingForTheBotsOwnRetry() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        discord.message = () -> Reply.error(500, 0);
        p.tick(); await("will retry", () -> state(offer).equals("PENDING")); p.idle();
        int before = discord.to(USER);
        assertTrue(before > 0);
        assertEquals(0, p.dms().turnOff(USER).stillSending());
        discord.message = Reply::ok;
        time = time.plus(Duration.ofHours(2)); p.tick(); p.idle();
        assertEquals(before, discord.to(USER));
        assertEquals("CANCELLED", state(offer));
    }

    @Test void inFlightIsSaidAndNeverKeepsDmsOn() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        p.tick(); await("out", () -> discord.to(USER) == 1);
        long from = System.nanoTime();
        assertEquals(new FreebieDmService.Off(true, 1), p.dms().turnOff(USER));
        assertTrue(System.nanoTime() - from < Duration.ofSeconds(3).toNanos(), "a short wait");
        assertEquals(0, rows());
        assertEquals(new FreebieDmService.Off(false, 1), p.dms().turnOff(USER), "said again");
        go.countDown(); p.idle();
        assertEquals("SENT", state(offer));
        assertEquals(new FreebieDmService.Off(false, 0), p.dms().turnOff(USER));
    }

    @Test void inFlightAndAnsweredInTimeIsNotMentioned() {
        var p = new Process(); subscribed(p);
        queued();
        discord.message = () -> { pause(200); return Reply.ok(); };
        p.tick(); await("out", () -> discord.to(USER) == 1);
        assertEquals(new FreebieDmService.Off(true, 0), p.dms(Duration.ofSeconds(4)).turnOff(USER));
    }

    @Test void offIsSavedBeforeTheWait() throws Exception {
        var p = new Process(); subscribed(p);
        queued();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        p.tick(); await("out", () -> discord.to(USER) == 1);
        var off = CompletableFuture.supplyAsync(() -> p.dms(Duration.ofSeconds(4)).turnOff(USER));
        await("saved", () -> rows() == 0);
        assertFalse(off.isDone(), "still waiting, already off");
        go.countDown();
        assertEquals(0, off.get(10, TimeUnit.SECONDS).stillSending());
    }

    @Test void offThenOnAgainWithAnOldDmRateLimited() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        firstIsRateLimited(); limited(p);
        p.dms().turnOff(USER);
        subscribed(p);
        p.idle(); pause(1500);
        assertEquals(1, discord.to(USER), "the old DM never goes out under the new subscription");
        assertEquals("CANCELLED", state(offer));
        String next = queued();
        p.tick(); await("the new one's DM", () -> state(next).equals("SENT"));
    }

    /** A subscription and a queued DM as stored before contract v5: neither has a subscription ID. */
    String beforeV5(Process p) {
        subscribed(p);
        db.getCollection(FreebieDmSubscribers.COLLECTION).updateOne(eq("_id", USER), combine(
                com.mongodb.client.model.Updates.unset("sub"), com.mongodb.client.model.Updates.unset("rev")));
        String offer = queued();
        jobs().updateOne(job(offer), com.mongodb.client.model.Updates.unset("sub"));
        return offer;
    }

    @Test void aSubscriptionFromBeforeV5StillGetsItsDm() {
        var p = new Process();
        String offer = beforeV5(p);
        p.tick(); await("sent", () -> state(offer).equals("SENT"));
        assertEquals(1, discord.to(USER));
        assertEquals(new FreebieDmService.Off(true, 0), p.dms().turnOff(USER));
        assertEquals(0, rows());
    }

    @Test void offThenOnAgainWithAnOldDmFromBeforeV5() {
        var p = new Process();
        String offer = beforeV5(p);
        firstIsRateLimited(); limited(p);
        p.dms().turnOff(USER);
        subscribed(p);
        p.idle(); pause(1500);
        assertEquals(1, discord.to(USER), "the old DM never goes out under the new subscription");
        assertEquals("CANCELLED", state(offer));
    }

    @Test void offThenOnAgainWithAQueuedDmFromBeforeV5() {
        var p = new Process();
        String offer = beforeV5(p);
        p.dms().turnOff(USER);
        subscribed(p);
        p.tick(); p.idle();
        assertEquals(0, discord.to(USER));
        assertEquals("CANCELLED", state(offer));
    }

    @Test void offThenOnAgainWithAnOldDmBeingPrepared() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        var go = new CountDownLatch(1);
        discord.open = held(go, Reply.ok());
        p.tick(); await("opening", () -> discord.opened.get() == 1);
        p.dms().turnOff(USER);
        subscribed(p);
        go.countDown(); p.idle();
        assertEquals(0, discord.to(USER));
        assertEquals("CANCELLED", state(offer));
    }

    @Test void aSectionNoLongerFollowedStopsADmWaitingOutARateLimit() {
        var p = new Process(); subscribed(p);
        String offer = queued();
        firstIsRateLimited(); limited(p);
        assertEquals(Subscribed.EDITED, p.on(p.dms().version(USER), MOBILE));
        p.idle(); pause(1500);
        assertEquals(1, discord.to(USER));
        assertEquals("CANCELLED", state(offer));
        assertEquals(1, rows());
    }

    @Test void theOwnersSwitchStopsADmWaitingOutARateLimit() {
        var p = new Process(); subscribed(p);
        queued();
        firstIsRateLimited(); limited(p);
        p.on = false;
        p.idle(); pause(1500);
        assertEquals(1, discord.to(USER));
        assertEquals(1, rows(), "the subscription stays");
    }

    /** Turn Off at a random moment, many times: nothing is asked of Discord afterwards. */
    @Test void atAnyMoment() {
        var random = new Random(7);
        var p = new Process();
        for (int round = 0; round < 60; round++) {
            subscribed(p);
            String offer = queued();
            int style = round % 3, start = discord.posts.size(), slow = random.nextInt(30);
            discord.message = () -> {
                if (style == 1) pause(slow);
                return style == 2 && discord.posts.size() == start + 1 ? Reply.rateLimited(0.2) : Reply.ok();
            };
            p.tick();
            java.util.concurrent.locks.LockSupport.parkNanos(random.nextInt(60_000_000));
            p.dms(Duration.ofMillis(40)).turnOff(USER);
            pause(30); // One that passed its check just before may still be on the wire.
            int after = discord.posts.size();
            if (round % 2 == 0) subscribed(p);
            p.idle(); pause(style == 2 ? 300 : 20);
            assertEquals(after, discord.posts.size(), "round " + round);
            assertTrue(Set.of("SENT", "CANCELLED").contains(state(offer)), "round " + round + ": " + state(offer));
            p.dms().turnOff(USER);
            time = time.plusSeconds(90);
            // The daily limit survives off and on; here every round starts below it, however many got through so far.
            db.getCollection(FreebieDmSubscribers.COLLECTION).updateMany(eq("_id", USER), set("dayCount", 0));
        }
        assertEquals(0, p.gate.people());
    }

    // ------------------------------------------------------------------ a restart, and two processes in a deploy

    @Test void aRestartInTheMiddle() {
        var old = new Process(); subscribed(old);
        String submitted = queued(), claimed = queued();
        // The old process died: one DM submitted without an answer, one only claimed.
        var lease = combine(set("state", "SENDING"), set("leaseToken", "dead"), set("leaseUntil", Date.from(time.plusSeconds(180))));
        jobs().updateOne(job(submitted), combine(lease, set("verifyFirst", true), set("submittedAt", Date.from(time))));
        jobs().updateOne(job(claimed), lease);
        var p = new Process();
        assertEquals(new FreebieDmService.Off(true, 1), p.dms().turnOff(USER), "it may have arrived");
        assertEquals("CANCELLED", state(claimed));
        time = time.plus(Duration.ofMinutes(5));
        subscribed(p);
        p.tick(); p.idle();
        assertEquals(0, discord.to(USER), "neither goes out after the restart");
        assertEquals("CANCELLED", state(submitted));
        assertEquals(0, p.dms().turnOff(USER).stillSending());
    }

    @Test void aVersionFromBeforeARestartIsRefused() {
        var old = new Process();
        String version = old.dms().version(USER);
        var p = new Process();
        assertEquals(Subscribed.CONFLICT, p.on(version, PC));
        assertEquals(0, rows());
        // A subscription's version is in the database and survives.
        subscribed(p);
        assertEquals(Subscribed.EDITED, new Process().on(p.dms().version(USER), MOBILE));
    }

    @Test void anotherProcessPreparingTheDm() {
        var other = new Process(); var p = new Process(); subscribed(p);
        String offer = queued();
        var go = new CountDownLatch(1);
        discord.open = held(go, Reply.ok());
        other.tick(); await("opening", () -> discord.opened.get() == 1);
        assertEquals(0, p.dms().turnOff(USER).stillSending());
        subscribed(p);
        go.countDown(); other.idle();
        assertEquals(0, discord.to(USER));
        assertEquals("CANCELLED", state(offer));
    }

    @Test void anotherProcessAlreadySendingIt() {
        var other = new Process(); var p = new Process(); subscribed(p);
        queued();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        other.tick(); await("out", () -> discord.to(USER) == 1);
        assertEquals(1, p.dms().turnOff(USER).stillSending());
        go.countDown(); other.idle();
        assertEquals(0, p.dms().turnOff(USER).stillSending());
    }

    @Test void turnOffInOneProcessDuringTheOthersConsentDm() throws Exception {
        var other = new Process(); var p = new Process();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        var saving = CompletableFuture.supplyAsync(() -> other.on(other.dms().version(USER), PC));
        await("consent is out", () -> discord.to(USER) == 1);
        assertTrue(p.dms().turnOff(USER).was(), "the pending setup is cancelled");
        go.countDown();
        assertEquals(Subscribed.CONFLICT, saving.get(20, TimeUnit.SECONDS));
        assertEquals(0, rows());
    }

    // ------------------------------------------------------------------ consent and test DMs

    @Test void turnOffCancelsAConsentInFlight() throws Exception {
        var p = new Process();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        String version = p.dms().version(USER);
        var saving = CompletableFuture.supplyAsync(() -> p.on(version, PC));
        await("consent is out", () -> discord.to(USER) == 1);
        assertEquals(FreebieDmService.State.PENDING, p.dms().status(USER).state());
        assertEquals(new FreebieDmService.Off(true, 1), p.dms().turnOff(USER));
        go.countDown();
        assertEquals(Subscribed.CONFLICT, saving.get(20, TimeUnit.SECONDS));
        assertEquals(0, rows());
        assertEquals(Subscribed.CONFLICT, p.on(version, PC), "the same request again");
        assertEquals(1, discord.to(USER));
    }

    @Test void turnOffStopsAConsentWaitingOutARateLimit() throws Exception {
        var p = new Process();
        firstIsRateLimited();
        var saving = CompletableFuture.supplyAsync(() -> p.on(p.dms().version(USER), PC));
        await("limited", () -> discord.to(USER) == 1);
        pause(50);
        p.dms().turnOff(USER);
        assertEquals(Subscribed.CONFLICT, saving.get(20, TimeUnit.SECONDS));
        pause(1200);
        assertEquals(1, discord.to(USER));
        assertEquals(0, rows());
    }

    @Test void aSaveWaitingWhenTurnOffArrivesFails() {
        var p = new Process();
        String off = p.dms().version(USER);
        p.dms().turnOff(USER);
        assertEquals(Subscribed.CONFLICT, p.on(off, PC));
        subscribed(p);
        String on = p.dms().version(USER);
        p.dms().turnOff(USER);
        for (int i = 0; i < 3; i++) {
            assertEquals(Subscribed.CONFLICT, p.on(on, PC));
            assertEquals(Subscribed.CONFLICT, p.on(off, PC));
            p.dms().turnOff(USER);
        }
        assertEquals(0, rows());
        assertEquals(0, discord.to(USER));
    }

    @Test void aVersionNeverComesBack() {
        var p = new Process();
        var seen = new HashSet<String>();
        for (int i = 0; i < 20; i++) {
            assertTrue(seen.add(p.dms().version(USER)));
            subscribed(p);
            assertTrue(seen.add(p.dms().version(USER)));
            assertEquals(Subscribed.EDITED, p.on(p.dms().version(USER), PC)); // The same sections again are a change too.
            assertTrue(seen.add(p.dms().version(USER)));
            p.dms().turnOff(USER);
        }
    }

    @Test void whatDiscordSaysAboutTheConsentDm() {
        var p = new Process();
        Map<Reply, Subscribed> answers = new LinkedHashMap<>();
        answers.put(Reply.error(403, 50007), Subscribed.DM_CLOSED);
        answers.put(Reply.error(403, 50278), Subscribed.NO_SHARED_SERVER);
        answers.put(Reply.error(500, 0), Subscribed.DM_UNKNOWN);
        answers.forEach((reply, expected) -> {
            discord.message = () -> reply;
            assertEquals(expected, p.on(p.dms().version(USER), PC));
            assertEquals(0, rows());
        });
        discord.message = Reply::ok;
        assertEquals(Subscribed.SUBSCRIBED, p.on(p.dms().version(USER), PC), "trying again works");
        assertEquals(1, rows());
    }

    @Test void jdasRetriesOfOneConsentDmAreOneMessageToDiscord() {
        var p = new Process();
        discord.message = () -> Reply.error(502, 0);
        assertEquals(Subscribed.DM_UNKNOWN, p.on(p.dms().version(USER), PC));
        assertTrue(discord.nonces.size() > 1, "JDA retried");
        assertEquals(1, Set.copyOf(discord.nonces).size());
        assertTrue(discord.nonces.get(0).endsWith(" true"), discord.nonces.get(0));
        assertEquals(Subscribed.DM_UNKNOWN, p.on(p.dms().version(USER), PC));
        assertEquals(2, Set.copyOf(discord.nonces).size(), "trying again is a new message");
    }

    @Test void aTestDmFromBeforeTurnOffNeverLeaves() throws Exception {
        var p = new Process(); subscribed(p);
        firstIsRateLimited();
        var personal = PersonalSettings.live(() -> p.jda, p.gate, () -> Optional.of(p.dms()));
        String round = personal.round(USER);
        var test = CompletableFuture.supplyAsync(() -> personal.testDm(USER, round));
        await("limited", () -> discord.to(USER) == 1);
        pause(50);
        p.dms().turnOff(USER);
        assertEquals("CONFLICT", test.get(20, TimeUnit.SECONDS).orElseThrow().outcome().name());
        assertEquals("CONFLICT", personal.testDm(USER, round).orElseThrow().outcome().name(), "one that was still waiting its turn");
        pause(1200);
        assertEquals(1, discord.to(USER));
        assertEquals("DONE", personal.testDm(USER, personal.round(USER)).orElseThrow().outcome().name(), "asked for afterwards");
    }

    // ------------------------------------------------------------------ off for everyone, against consent and test DMs

    enum Kind { CONSENT, TEST }

    /** Asks for the DM and answers with the contract's reason; a consent DM never leaves anything on. */
    Callable<String> asked(Kind kind, Process p) {
        if (kind == Kind.TEST) {
            subscribed(p);
            var personal = PersonalSettings.live(() -> p.jda, p.gate, () -> Optional.of(p.dms()));
            String round = personal.round(USER);
            return () -> personal.testDm(USER, round).orElseThrow().outcome().reason();
        }
        String version = p.dms().version(USER);
        return () -> { var r = p.on(version, PC); assertEquals(0, rows(), "nothing is on"); return org.bunnys.bunnynexus.settings.DmSettings.answer(r, PC).outcome().reason(); };
    }
    CompletableFuture<String> ask(Kind kind, Process p) {
        var call = asked(kind, p);
        return CompletableFuture.supplyAsync(() -> { try { return call.call(); } catch (Exception e) { throw new CompletionException(e); } });
    }

    @ParameterizedTest @EnumSource(Kind.class) void offForEveryoneBeforeTheFirstAttempt(Kind kind) throws Exception {
        var p = new Process();
        var go = new CountDownLatch(1);
        discord.open = held(go, Reply.ok());
        var asked = ask(kind, p);
        await("opening", () -> discord.opened.get() == 1);
        p.on = false;
        go.countDown();
        assertEquals("disabled", asked.get(20, TimeUnit.SECONDS));
        assertEquals(0, discord.to(USER));
        assertEquals(0, p.gate.people());
    }

    @ParameterizedTest @EnumSource(Kind.class) void offForEveryoneWhileWaitingOutAnothersRateLimit(Kind kind) throws Exception {
        var p = new Process();
        firstIsRateLimited();
        p.jda.openPrivateChannelById(USER).complete().sendMessage("another message to the same channel").queue(m -> {}, e -> {});
        await("limited", () -> discord.to(USER) == 1);
        pause(50);
        int opened = discord.opened.get();
        var asked = ask(kind, p);
        await("opened", () -> discord.opened.get() > opened || p.gate.people() > 0);
        pause(300);
        p.on = false;
        assertEquals("disabled", asked.get(20, TimeUnit.SECONDS), "nothing of its own had left");
        pause(300);
        assertEquals(2, discord.to(USER), "only the other message");
    }

    @ParameterizedTest @EnumSource(Kind.class) void offForEveryoneDuringItsOwnRateLimitWait(Kind kind) throws Exception {
        var p = new Process();
        firstIsRateLimited();
        var asked = ask(kind, p);
        await("limited", () -> discord.to(USER) == 1);
        pause(50);
        p.on = false;
        assertEquals("dm_unknown", asked.get(20, TimeUnit.SECONDS), "an attempt left, and JDA doesn't say what came of it");
        pause(1200);
        assertEquals(1, discord.to(USER), "no further attempt");
    }

    @ParameterizedTest @EnumSource(Kind.class) void offForEveryoneBetweenJdasRetries(Kind kind) throws Exception {
        var p = new Process();
        discord.message = () -> Reply.error(502, 0);
        var asked = ask(kind, p);
        await("tried", () -> discord.to(USER) >= 1);
        p.on = false;
        assertEquals("dm_unknown", asked.get(20, TimeUnit.SECONDS));
        pause(1200);
        assertTrue(discord.to(USER) <= 2, "at most the retry that was already past its check, not all of JDA's: " + discord.to(USER));
    }

    @ParameterizedTest @EnumSource(Kind.class) void offForEveryoneIsRefusedAtOnce(Kind kind) throws Exception {
        var p = new Process();
        var call = asked(kind, p);
        p.on = false;
        assertEquals("disabled", call.call());
        assertEquals(0, discord.to(USER));
    }

    @Test void aConsentDeliveredWhileOffForEveryoneActivatesNothing() throws Exception {
        var p = new Process();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        var asked = ask(Kind.CONSENT, p);
        await("consent is out", () -> discord.to(USER) == 1);
        p.on = false;
        go.countDown();
        assertEquals("disabled", asked.get(20, TimeUnit.SECONDS));
        assertEquals(0, rows());
        p.on = true;
        assertEquals(Subscribed.SUBSCRIBED, p.on(p.dms().version(USER), PC), "trying again works");
    }

    // ------------------------------------------------------------------ changes against each other

    @Test void twoTabs() throws Exception {
        var p = new Process();
        String v = p.dms().version(USER);
        var on = FreebieLifecycleIT.race(2, () -> p.on(v, PC));
        assertEquals(1, on.stream().filter(r -> r == Subscribed.SUBSCRIBED).count(), on.toString());
        assertEquals(1, discord.to(USER), "one consent DM");
        String w = p.dms().version(USER);
        var edits = FreebieLifecycleIT.race(2, () -> p.on(w, MOBILE));
        assertEquals(Set.of(Subscribed.EDITED, Subscribed.CONFLICT), new HashSet<>(edits));
    }

    @Test void unsubscribeInDiscordAgainstAWebSave() throws Exception {
        var p = new Process();
        for (int i = 0; i < 40; i++) {
            if (i % 2 == 0) subscribed(p);
            String v = p.dms().version(USER);
            var save = CompletableFuture.supplyAsync(() -> p.on(v, MOBILE));
            pause(i % 7);
            p.dms(Duration.ofSeconds(2)).turnOff(USER);
            var result = save.get(20, TimeUnit.SECONDS);
            assertEquals(0, rows(), "round " + i + ": " + result);
        }
    }

    // ------------------------------------------------------------------ Subscribe in Discord

    org.bunnys.buttons.FreebieDmToggle.Result subscribe(Process p, org.bunnys.bunnynexus.botapi.RateLimiter limiter, String codes) {
        return org.bunnys.buttons.FreebieDmToggle.on(p.dms(), limiter, USER, FreebieDm.codes(new String[]{FreebieDm.RESUBSCRIBE_PREFIX, codes}),
                (data, ticket) -> FreebieDmDelivery.send(p.jda, USER, data, ticket));
    }
    static org.bunnys.bunnynexus.botapi.RateLimiter limiter() { return new org.bunnys.bunnynexus.botapi.RateLimiter(Clock.systemUTC()); }

    @Test void twoQuickSubscribePressesSendOneConsentDm() throws Exception {
        var p = new Process(); var limiter = limiter();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        var first = CompletableFuture.supplyAsync(() -> subscribe(p, limiter, FreebieSection.encode(PC)));
        await("consent is out", () -> discord.to(USER) == 1);
        var second = subscribe(p, limiter, FreebieSection.encode(PC));
        assertTrue(second.swap().isEmpty(), "the second press is told to wait: " + second.text());
        go.countDown();
        assertTrue(first.get(20, TimeUnit.SECONDS).swap().isPresent(), "the first turns into Unsubscribe");
        assertEquals(1, discord.to(USER), "one consent DM");
        // Pressed at the same moment.
        p.dms().turnOff(USER);
        int before = discord.to(USER);
        var both = FreebieLifecycleIT.race(2, () -> subscribe(p, limiter, FreebieSection.encode(PC)));
        assertEquals(1, discord.to(USER) - before, "one consent DM: " + both);
        assertEquals(FreebieDmService.State.ON, p.dms().status(USER).state());
    }

    @Test void subscribeAgainstAWebTurnOff() throws Exception {
        var p = new Process();
        var go = new CountDownLatch(1);
        discord.message = held(go, Reply.ok());
        var pressed = CompletableFuture.supplyAsync(() -> subscribe(p, limiter(), FreebieSection.encode(PC)));
        await("consent is out", () -> discord.to(USER) == 1);
        assertTrue(p.dms().turnOff(USER).was(), "the website's Turn Off");
        go.countDown();
        var r = pressed.get(20, TimeUnit.SECONDS);
        assertTrue(r.swap().isEmpty(), "Subscribe stays: " + r.text());
        assertEquals(0, rows());
        // Turn Off once the press is under way, with Discord answering the consent DM at different moments.
        for (int i = 0; i < 20; i++) {
            final int wait = i % 5;
            discord.message = () -> { pause(wait); return Reply.ok(); };
            int before = discord.to(USER);
            var again = CompletableFuture.supplyAsync(() -> subscribe(p, limiter(), FreebieSection.encode(PC)));
            await("round " + i + ": consent is out", () -> discord.to(USER) > before);
            p.dms(Duration.ofSeconds(2)).turnOff(USER);
            var result = again.get(20, TimeUnit.SECONDS);
            assertNotEquals(FreebieDmService.State.ON, p.dms().status(USER).state(), "round " + i + ": off wins");
            // Unsubscribe only when DMs were on before Turn Off came (Discord answered first); then the answer says so too.
            assertEquals(result.swap().isPresent(), result.text().startsWith("**Free-game DMs are on**"), "round " + i + ": " + result);
        }
    }

    @Test void subscribeWhileOffForEveryone() {
        var p = new Process();
        p.on = false;
        var r = subscribe(p, limiter(), FreebieSection.encode(PC));
        assertEquals("Personal DM alerts are turned off right now.", r.text());
        assertTrue(r.swap().isEmpty());
        assertEquals(0, discord.to(USER));
        assertEquals(0, rows());
    }

    @Test void tamperedSubscribeButtonsTurnNothingOn() {
        var p = new Process();
        for (String codes : List.of("?", FreebieSection.encode(PC) + "?", FreebieSection.encode(PC) + FreebieSection.encode(PC), "400000000000000002", "")) {
            var r = subscribe(p, limiter(), codes);
            assertTrue(r.picker().isPresent() && r.swap().isEmpty(), codes + ": the picker, nothing else");
        }
        assertEquals(0, discord.to(USER));
        assertEquals(0, rows());
    }

    @Test void deletionAgainstASave() throws Exception {
        var p = new Process();
        var data = new UserData(db, new WebSessions(db.getCollection(WebSessions.COLLECTION), clock), new UserData.Local() {
            @Override public Runnable forget(String user) { return () -> p.gate.forget(user, Duration.ZERO); }
            @Override public int leaving(String user) { return p.gate.forget(user, Duration.ofSeconds(2)); }
        }, clock);
        for (int i = 0; i < 30; i++) {
            if (i % 2 == 0) { subscribed(p); queued(); p.tick(); }
            String v = p.dms().version(USER);
            var save = CompletableFuture.supplyAsync(() -> p.on(v, MOBILE));
            pause(i % 9);
            data.delete(USER);
            save.get(20, TimeUnit.SECONDS);
            int after = discord.to(USER);
            p.idle(); pause(30);
            assertEquals(0, rows(), "round " + i);
            assertEquals(0, jobs().countDocuments(eq("userId", USER)));
            assertEquals(after, discord.to(USER), "round " + i);
        }
    }
}
