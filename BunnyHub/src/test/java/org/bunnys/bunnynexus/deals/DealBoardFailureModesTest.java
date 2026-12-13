package org.bunnys.bunnynexus.deals;

import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.bunnys.handler.cards.Card;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * How a deals board disappeared (docs/deals/05), one test per failure mode. Production, 2026-12-05 to 12-12: the
 * repost path deleted the old board first, then the new card was over Discord's 4000 characters and threw, so the
 * channel was left with no board and every refresh failed the same way.
 */
class DealBoardFailureModesTest {
    final DealBoardTest.Store store = new DealBoardTest.Store();
    final DealBoardTest.Discord discord = new DealBoardTest.Discord();
    final Instant now = Instant.parse("2026-12-12T13:00:00Z");

    DealBoard board() { return new DealBoard(store, discord, Clock.fixed(now, ZoneOffset.UTC), Duration.ZERO); }

    @BeforeEach void setUp() {
        store.add("1", DealRepository.Ping.NONE);
        store.add("2", DealRepository.Ping.NONE);
    }

    /** {@code perStore} deals in every store, with the longest titles, prices and badges a line can have. */
    DealSnapshot crowded(int perStore, String salt) {
        List<Deal> deals = new ArrayList<>();
        Set<String> lowest = new HashSet<>();
        for (DealStore s : DealStore.values()) {
            for (int i = 0; i < perStore; i++) {
                String id = s.choice + ":" + salt + i;
                String title = ("The Extremely Long Deluxe Collector's Edition of Game " + salt + i + " ").repeat(3);
                deals.add(new Deal(id, s, title, URI.create("https://example.com/" + s.choice + "/a-very-long-store-page-path-for-game-" + salt + i),
                        999_99, 9_999_99, 90, s.stars ? 47 : 97, 1_234_567, Optional.of(now.plus(Duration.ofDays(3))), false));
                lowest.add(id);
            }
        }
        return new DealSnapshot(deals, now, deals.size(), lowest);
    }

    /** The same deals a cent cheaper: the board's content changes, the games on it do not. */
    static DealSnapshot cheaper(DealSnapshot s) {
        return new DealSnapshot(s.deals().stream().map(d -> new Deal(d.id(), d.store(), d.title(), d.link(), d.saleCents() - 1, d.normalCents(),
                d.percentOff(), d.rating(), d.reviews(), d.endsAt(), d.critics())).toList(), s.fetchedAt(), s.rowsSeen(), s.lowest());
    }

    @Test void aBoardOverDiscordsLimitWouldHaveThrownNowItAlwaysFits() {
        for (int perStore : List.of(1, 4, 20, 120)) {
            var snapshot = crowded(perStore, "x");
            var card = DealCards.boardCard(snapshot, new DealCards.Notice(List.of("500000000000000001", "500000000000000002"), snapshot.deals()),
                    Optional.of("500000000000000003"));
            assertTrue(card.plainText().length() <= Card.MAX_TEXT, "fits at " + perStore + " per store");
            for (DealStore s : DealStore.values())
                assertTrue(card.plainText().contains("**" + s.label + "**"), "every store keeps its block: " + s);
            if (perStore > 1) assertTrue(card.plainText().contains("more on Steam"), "the rest is named, never silently cut");
        }
    }

    @Test void aRepostForNewGamesKeepsTheOldBoardUntilTheNewOneIsUp() {
        board().updateAll(crowded(4, "a"));
        discord.calls.clear();
        board().updateAll(crowded(120, "b"));
        assertEquals(List.of("post 1", "delete 1 m1", "post 2", "delete 2 m2"), discord.calls);
        assertEquals(Optional.of("m3"), store.boards.get("1").messageId());
    }

    @Test void aBoardThatFailsToUpdateKeepsItsLastGoodMessageAndOthersStillUpdate() {
        board().updateAll(crowded(4, "a"));
        discord.calls.clear();
        // Board 1 throws the way the oversized card did in production; board 2 must still update.
        var failing = new DealBoard.Discord() {
            @Override public boolean ready() { return true; }
            @Override public DealBoard.Result post(String guild, String channel, net.dv8tion.jda.api.utils.messages.MessageCreateData m) {
                if (guild.equals("1")) throw new IllegalStateException("Card text is 4210 characters; Discord allows 4000.");
                return discord.post(guild, channel, m);
            }
            @Override public DealBoard.Result edit(String guild, String channel, String message, MessageEditData m) { return discord.edit(guild, channel, message, m); }
            @Override public void delete(String guild, String channel, String message) { discord.delete(guild, channel, message); }
        };
        assertDoesNotThrow(() -> new DealBoard(store, failing, Clock.fixed(now, ZoneOffset.UTC), Duration.ZERO).updateAll(crowded(4, "b")));
        assertTrue(discord.calls.stream().noneMatch(c -> c.startsWith("delete 1")), "board 1 stays up: " + discord.calls);
        assertEquals(Optional.of("m1"), store.boards.get("1").messageId());
        assertTrue(store.boards.get("1").on(), "a card problem is not the server's fault");
        assertEquals(List.of("post 2", "delete 2 m2"), discord.calls, "the next board is still updated");
        assertEquals(DealBoard.Action.FAILED, new DealBoard(store, failing, Clock.fixed(now, ZoneOffset.UTC), Duration.ZERO).updateOne("1", crowded(4, "c")));
    }

    @Test void aRefreshWithNoDealsLeavesTheLastBoardAlone() {
        board().updateAll(crowded(4, "a"));
        discord.calls.clear();
        board().updateAll(new DealSnapshot(List.of(), now, 0));
        assertEquals(List.of(), discord.calls, "no edit to an empty board, no delete");
        assertEquals(Optional.of("m1"), store.boards.get("1").messageId());
    }

    @Test void aDeletedBoardIsPostedAgainAndTheNewIdIsUsedNextTime() {
        var first = crowded(4, "a");
        board().updateAll(first);
        discord.gone.add("m1");
        discord.calls.clear();
        var changed = cheaper(first);
        board().updateAll(changed);
        assertEquals(List.of("edit 1", "post 1", "edit 2"), discord.calls, "Unknown Message: recreated, not given up");
        assertEquals(Optional.of("m3"), store.boards.get("1").messageId(), "the new ID is saved");
        discord.calls.clear();
        board().updateAll(cheaper(changed));
        assertEquals(List.of("edit 1", "edit 2"), discord.calls, "the recreated board is edited in place");
    }

    @Test void afterARestartTheSavedMessageIsEditedNotPostedAgain() {
        var first = crowded(4, "a");
        board().updateAll(first);
        discord.calls.clear();
        // A restart: a new DealBoard with nothing in memory reads the saved board (message ID, games shown, content key).
        var restarted = new DealBoard(store, discord, Clock.fixed(now.plus(Duration.ofHours(3)), ZoneOffset.UTC), Duration.ZERO);
        restarted.updateAll(cheaper(first));
        assertEquals(List.of("edit 1", "edit 2"), discord.calls, "edited by its saved ID, no second board");
    }

    @Test void theEditIsBuiltOnlyFromWhatFits() {
        MessageEditData edit = DealCards.boardEdit(crowded(200, "z"), Optional.of("500000000000000003"));
        assertNotNull(edit);
    }
}
