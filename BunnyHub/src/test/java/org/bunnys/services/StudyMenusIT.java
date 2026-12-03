package org.bunnys.services;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistries;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.bunnys.handler.database.DB;
import org.bunnys.handler.database.MongoManager;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Other people's running sessions end safely: time kept, nothing deleted. Test-owned data only. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StudyMenusIT {
    static final String DEV = "400000000000000001", ONE = "400000000000000002", LONG = "400000000000000003", PAUSED = "400000000000000004", IDLE = "400000000000000005";
    LocalReplicaSet replica;
    MongoDatabase db;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { DB.init(null); if (replica != null) replica.close(); }

    @BeforeEach void fresh() {
        db = replica.client.getDatabase("study_" + UUID.randomUUID().toString().replace("-", ""));
        MongoDatabase typed = db.withCodecRegistry(CodecRegistries.fromRegistries(com.mongodb.MongoClientSettings.getDefaultCodecRegistry(),
                CodecRegistries.fromProviders(PojoCodecProvider.builder().automatic(true).build())));
        MongoManager manager = mock(MongoManager.class);
        when(manager.getDatabase()).thenReturn(typed);
        when(manager.getCollection(any(), any())).thenAnswer(call -> typed.getCollection(call.getArgument(1), call.<Class<?>>getArgument(0)));
        when(manager.startSession()).thenAnswer(call -> replica.client.startSession());
        DB.init(manager);
        for (String user : List.of(DEV, ONE, LONG, PAUSED, IDLE)) {
            db.getCollection("BunnyUsers").insertOne(new Document("userID", user).append("Rank", 0).append("RP", 0L).append("Subjects", List.of()).append("revision", 1L));
            var session = new Document("numberOfBreaks", 0).append("sessionTime", 0.0).append("sessionTopic", "CS-101").append("channelID", "c" + user)
                    .append("messageID", "m").append("sessionBreaks", new Document("sessionBreakTime", 0.0));
            Duration ago = user.equals(LONG) ? Duration.ofHours(60) : Duration.ofHours(1);
            if (!user.equals(IDLE)) session.append("sessionStartTime", Date.from(Instant.now().minus(ago)));
            if (user.equals(PAUSED)) session.get("sessionBreaks", Document.class).append("sessionBreakStart", Date.from(Instant.now().minus(Duration.ofMinutes(30))));
            db.getCollection("TimerData").insertOne(new Document("account", new Document("userID", user).append("lifetimeTime", 0.0)).append("sessionData", session)
                    .append("currentSemester", new Document("semesterName", "Fall").append("semesterTime", 0.0).append("longestSession", 0.0)
                            .append("semesterSubjects", List.of())).append("revision", 1L));
        }
    }

    Document timer(String user) { return db.getCollection("TimerData").find(eq("account.userID", user)).first(); }
    boolean running(String user) { return timer(user).get("sessionData", Document.class).get("sessionStartTime") != null; }
    double hours(String user) { return timer(user).get("currentSemester", Document.class).get("longestSession", Number.class).doubleValue() / 3600; }

    @Test void theyEndWithTheirTimeSavedAndTheDevelopersRunsOn() {
        Map<String, String> closed = new TreeMap<>();
        assertEquals(3, StudyMenus.endOthers(List.of(DEV), (user, menu) -> closed.put(user, menu[0])));
        assertEquals(Map.of(ONE, "c" + ONE, LONG, "c" + LONG, PAUSED, "c" + PAUSED), closed);
        assertTrue(running(DEV));
        for (String user : List.of(ONE, LONG, PAUSED, IDLE)) assertFalse(running(user), user);
        assertEquals(1, hours(ONE), 0.01);
        assertEquals(0.5, hours(PAUSED), 0.01, "the break isn't study time");
        assertEquals(10, hours(LONG), 0.01, "a session nobody ended counts for 10 hours at most");
        assertEquals(5, db.getCollection("TimerData").countDocuments(), "nothing is deleted");
        assertEquals(5, db.getCollection("BunnyUsers").countDocuments());
        assertEquals(0, StudyMenus.endOthers(List.of(DEV), (user, menu) -> fail()), "once is enough");
    }

    @Test void withoutDeveloperIdsNothingIsTouched() {
        assertEquals(0, StudyMenus.endOthers(List.of(), (user, menu) -> fail()));
        assertTrue(running(ONE));
    }
}
