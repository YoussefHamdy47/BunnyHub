package org.bunnys.bunnynexus.accounts;

import com.mongodb.MongoTimeoutException;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.result.DeleteResult;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Audit findings 2, 5 and 9 in {@link WebSessions}: a short timeout that fails fast, {@code authAt}, and the revoked list. */
class WebSessionsAuditTest {
    static final String TOKEN = "a".repeat(43);
    static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    static final class TestClock extends Clock {
        Instant now = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    final TestClock clock = new TestClock();
    @SuppressWarnings("unchecked") final MongoCollection<Document> docs = mock(MongoCollection.class);
    @SuppressWarnings("unchecked") final FindIterable<Document> found = mock(FindIterable.class);

    WebSessionsAuditTest() {
        when(docs.withTimeout(anyLong(), any(TimeUnit.class))).thenReturn(docs);
        when(docs.find(any(Bson.class))).thenReturn(found);
        when(docs.deleteOne(any(Bson.class))).thenReturn(DeleteResult.acknowledged(1));
    }

    static Document doc(Instant authAt) {
        Document d = new Document("_id", WebSessions.hash(TOKEN)).append("userId", "300000000000000001").append("name", "Bunny")
                .append("guilds", List.of()).append("createdAt", Date.from(NOW.minus(Duration.ofDays(1))))
                .append("seenAt", Date.from(NOW.minusSeconds(60))).append("expiresAt", Date.from(NOW.plus(Duration.ofDays(2))));
        if (authAt != null) d.append("authAt", Date.from(authAt));
        return d;
    }

    @Test void lookupsWaitAtMost1500MsThenFailFastFor5Seconds() {
        var sessions = new WebSessions(docs, clock);
        verify(docs).withTimeout(WebSessions.STORE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        when(found.first()).thenThrow(new MongoTimeoutException("no server"));
        assertThrows(StoreUnavailable.class, () -> sessions.find(TOKEN));
        assertThrows(StoreUnavailable.class, () -> sessions.find(TOKEN));
        verify(found, times(1)).first();   // the second failed at once, without asking MongoDB
        clock.now = clock.now.plus(WebSessions.FAIL_FAST_FOR);
        doReturn(doc(null)).when(found).first();
        assertTrue(sessions.find(TOKEN).isPresent(), "MongoDB is asked again after 5 s");
    }

    @Test void authAtIsTheLoginTimeAndOldSessionsUseTheirCreation() {
        when(found.first()).thenReturn(doc(NOW.minus(Duration.ofMinutes(3))));
        var s = new WebSessions(docs, clock).find(TOKEN).orElseThrow();
        assertTrue(s.freshLogin(NOW, Duration.ofMinutes(10)));
        assertFalse(s.freshLogin(NOW.plus(Duration.ofMinutes(8)), Duration.ofMinutes(10)));
        when(found.first()).thenReturn(doc(null));
        var old = new WebSessions(docs, clock).find(TOKEN).orElseThrow();
        assertEquals(old.createdAt(), old.authAt(), "sessions from before authAt count from their creation");
    }

    @Test void aLogoutDuringALookupWinsForTheWhole30Seconds() {
        var sessions = new WebSessions(docs, clock);
        // The lookup is reading MongoDB when the logout runs; MongoDB still answers with the session it read.
        when(found.first()).thenAnswer(a -> {
            sessions.delete(TOKEN);
            return doc(null);
        });
        assertEquals(Optional.empty(), sessions.find(TOKEN), "the logout won");
        when(found.first()).thenReturn(doc(null));   // as if the delete hadn't reached the replica we read from
        assertEquals(Optional.empty(), sessions.find(TOKEN), "and nothing put it back in the cache");
        clock.now = clock.now.plus(WebSessions.REVOKED_FOR).plusSeconds(1);
        assertTrue(sessions.find(TOKEN).isPresent(), "after 30 s only MongoDB decides (the delete has long landed there)");
    }
}
