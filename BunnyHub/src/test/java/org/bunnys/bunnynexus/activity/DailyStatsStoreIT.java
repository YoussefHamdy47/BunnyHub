package org.bunnys.bunnynexus.activity;

import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DailyStatsStoreIT {
    LocalReplicaSet replica;
    DailyStatsStore store;
    final String app = "795361755223556116";
    final LocalDate day = LocalDate.of(2026, 12, 14);
    final Instant now = Instant.parse("2026-12-14T10:00:00Z");

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }
    @BeforeEach void fresh() { store = new DailyStatsStore(replica.client.getDatabase("activity_" + UUID.randomUUID().toString().replace("-", ""))); }

    @Test void aSuccessfulDayIsRememberedAcrossNewWorkersAndTomorrowCanSend() {
        var claim = store.claim(app, day, now).orElseThrow();
        assertFalse(store.alreadySent(app, day));
        store.sent(claim, "100000000000000001", now);
        assertTrue(store.alreadySent(app, day));
        assertTrue(store.claim(app, day, now.plusSeconds(3600)).isEmpty());
        assertTrue(store.claim(app, day.plusDays(1), now.plusSeconds(86400)).isPresent());
    }

    @Test void overlappingDeploymentsHaveOnlyOneWinner() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var tasks = IntStream.range(0, 8).mapToObj(i -> (Callable<Boolean>) () -> store.claim(app, day, now).isPresent()).toList();
            long winners = 0;
            for (var result : pool.invokeAll(tasks)) if (result.get()) winners++;
            assertEquals(1, winners);
        }
    }

    @Test void failedSendsCanRetryButAnOldWorkerCannotReleaseOrFinishANewerLease() {
        var old = store.claim(app, day, now).orElseThrow();
        assertTrue(store.claim(app, day, now.plusSeconds(60)).isEmpty());
        var newer = store.claim(app, day, now.plusSeconds(601)).orElseThrow();
        store.release(old);
        store.sent(old, "old", now.plusSeconds(602));
        assertFalse(store.alreadySent(app, day));
        assertTrue(store.claim(app, day, now.plusSeconds(603)).isEmpty());
        store.release(newer);
        var retry = store.claim(app, day, now.plusSeconds(604)).orElseThrow();
        store.sent(retry, "new", now.plusSeconds(605));
        assertTrue(store.alreadySent(app, day));
    }
}
