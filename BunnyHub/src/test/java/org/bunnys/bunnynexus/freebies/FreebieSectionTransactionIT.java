package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoDatabase;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Audit finding 3: a section save is one transaction against a real replica set, so it lands whole or not at all: a
 * move never leaves the section in both channels, and a save that would pass the channel limit leaves nothing behind.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebieSectionTransactionIT {
    LocalReplicaSet replica;
    FreebieSubscriptions subscriptions;
    final AtomicInteger sessionsStarted = new AtomicInteger();
    final String guild = "100000000000000001";
    final Instant now = Instant.parse("2026-12-01T12:00:00Z");

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }
    @BeforeEach void fresh() {
        MongoDatabase db = replica.client.getDatabase("section_tx_" + UUID.randomUUID().toString().replace("-", ""));
        db.createCollection(FreebieSubscriptions.COLLECTION);
        subscriptions = new FreebieSubscriptions(db, () -> { sessionsStarted.incrementAndGet(); return replica.client.startSession(); });
        subscriptions.installIndexes();
    }

    Set<String> channelsOf(FreebieSection section) {
        Set<String> out = new TreeSet<>();
        subscriptions.forGuild(guild).stream().filter(s -> s.store().section() == section).forEach(s -> out.add(s.channelId()));
        return out;
    }

    @Test void aMoveIsWholeAndRunsInATransaction() {
        var stores = EnumSet.of(FreebieStore.EPIC, FreebieStore.STEAM);
        assertEquals(FreebieSubscriptions.SaveResult.CREATED,
                subscriptions.setSection(guild, FreebieSection.MAJOR_PC, "200000000000000001", stores, Optional.empty(), false, 6, true, "42", now));
        assertEquals(FreebieSubscriptions.SaveResult.CREATED,
                subscriptions.setSection(guild, FreebieSection.MAJOR_PC, "200000000000000002", stores, Optional.of("400000000000000001"), false, null, null, "42", now));
        assertEquals(Set.of("200000000000000002"), channelsOf(FreebieSection.MAJOR_PC), "the old channel is gone in the same commit");
        assertEquals(2, sessionsStarted.get(), "each save was one transaction");
        assertTrue(subscriptions.forGuild(guild).stream().allMatch(s -> s.roleId().equals(Optional.of("400000000000000001"))));
    }

    @Test void aSavePastTheChannelLimitLeavesNothingBehind() {
        // Fill the server's channels with other sections' launchers, one channel each.
        List<FreebieStore> others = Arrays.stream(FreebieStore.values()).filter(s -> s.section() != null && s.section() != FreebieSection.MAJOR_PC)
                .limit(FreebieSubscriptions.MAX_CHANNELS_PER_GUILD).toList();
        for (int i = 0; i < others.size(); i++)
            subscriptions.save(new FreebieSubscriptions.Subscription(guild, "20000000000000010" + i, others.get(i), Optional.empty()), "42", now);
        int before = subscriptions.forGuild(guild).size();
        assertEquals(FreebieSubscriptions.SaveResult.LIMIT_REACHED, subscriptions.setSection(guild, FreebieSection.MAJOR_PC, "200000000000000009",
                EnumSet.of(FreebieStore.EPIC), Optional.empty(), false, null, null, "42", now));
        assertEquals(before, subscriptions.forGuild(guild).size(), "nothing of the refused save was written");
        assertTrue(channelsOf(FreebieSection.MAJOR_PC).isEmpty());
    }
}
