package org.bunnys.services;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistries;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.bunnys.commands.Timer;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;
import org.bunnys.handler.database.DB;
import org.bunnys.handler.database.MongoManager;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Release check 2026-12: study timers stay public in this release. Starting the bot ends no one's running session,
 * and /timer and its buttons and forms are not limited to developers. Test-owned data only.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StudyTimersStayPublicIT {
    static final String DEV = "400000000000000001", MEMBER = "400000000000000002", PAUSED = "400000000000000003";
    LocalReplicaSet replica;
    MongoDatabase db;
    MongoManager manager;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { DB.init(null); if (replica != null) replica.close(); }

    @BeforeEach void fresh() {
        db = replica.client.getDatabase("study_" + UUID.randomUUID().toString().replace("-", ""));
        MongoDatabase typed = db.withCodecRegistry(CodecRegistries.fromRegistries(com.mongodb.MongoClientSettings.getDefaultCodecRegistry(),
                CodecRegistries.fromProviders(PojoCodecProvider.builder().automatic(true).build())));
        manager = mock(MongoManager.class);
        when(manager.isConnected()).thenReturn(true);
        when(manager.getDatabase()).thenReturn(typed);
        when(manager.getCollection(any(), any())).thenAnswer(call -> typed.getCollection(call.getArgument(1), call.<Class<?>>getArgument(0)));
        when(manager.startSession()).thenAnswer(call -> replica.client.startSession());
        DB.init(manager);
        for (String user : List.of(DEV, MEMBER, PAUSED)) {
            var session = new Document("numberOfBreaks", 0).append("sessionTime", 0.0).append("sessionTopic", "CS-101").append("channelID", "c" + user)
                    .append("messageID", "m").append("sessionStartTime", Date.from(Instant.now().minus(Duration.ofHours(3))))
                    .append("sessionBreaks", new Document("sessionBreakTime", 0.0));
            if (user.equals(PAUSED)) session.get("sessionBreaks", Document.class).append("sessionBreakStart", Date.from(Instant.now().minus(Duration.ofMinutes(30))));
            db.getCollection("BunnyUsers").insertOne(new Document("userID", user).append("Rank", 0).append("RP", 0L).append("Subjects", List.of()).append("revision", 1L));
            db.getCollection("TimerData").insertOne(new Document("account", new Document("userID", user).append("lifetimeTime", 0.0)).append("sessionData", session)
                    .append("currentSemester", new Document("semesterName", "Fall").append("semesterTime", 0.0).append("longestSession", 0.0)
                            .append("semesterSubjects", List.of())).append("revision", 1L));
        }
    }

    List<Document> timers() { return db.getCollection("TimerData").find().into(new ArrayList<>()); }

    @Test void startingTheBotEndsNoOnesSession() throws Exception {
        var before = timers();
        BunnyHub client = mock(BunnyHub.class, RETURNS_DEEP_STUBS);
        when(client.getMongoManager()).thenReturn(manager);
        when(client.getCommandRegistry().getDeveloperIds()).thenReturn(List.of(DEV));
        when(client.getJDA()).thenReturn(null);
        var menus = new StudyMenus();
        menus.start(client);
        // Nothing may be left to run later either: startup work scheduled for after login is not allowed.
        assertEquals(BunnyService.class, StudyMenus.class.getMethod("start", BunnyHub.class).getDeclaringClass(),
                "study menus do no work at startup");
        menus.shutdown();
        assertEquals(before, timers(), "every running session, paused one included, is untouched");
        for (String user : List.of(DEV, MEMBER, PAUSED))
            assertNotNull(db.getCollection("TimerData").find(eq("account.userID", user)).first().get("sessionData", Document.class).get("sessionStartTime"), user);
    }

    @Test void timerIsPublicAsOnMain() {
        var timer = new Timer(null);
        assertFalse(timer.isTestOnly(), "every server");
        assertFalse(timer.isDeveloperOnly(), "everyone");
        for (var button : List.of(new org.bunnys.buttons.SessionMenuButtons(), new org.bunnys.buttons.GPAMenuButtons(),
                new org.bunnys.buttons.LongSessionButtons(), new org.bunnys.buttons.SemesterEndButtons()))
            assertFalse(button.developersInTestServersOnly(), button.getClass().getSimpleName());
        for (var modal : List.of(new org.bunnys.modals.LongSessionModal(), new org.bunnys.modals.SemesterEndModal()))
            assertFalse(modal.developersInTestServersOnly(), modal.getClass().getSimpleName());
    }
}
