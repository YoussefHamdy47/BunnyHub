package org.bunnys.bunnynexus.deals;

import com.mongodb.client.MongoDatabase;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every Deals Board settings change (channel, ping role, launchers, cooldown, mode) on the real repository, with a
 * Discord stand-in that keeps the channel's messages. The rule: a board message is never deleted unless its
 * replacement is up, so a change can never leave the channel empty, even when the new post can't go out right away.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DealBoardChangeIT {
    static final String GUILD = "100000000000000001", ADMIN = "100000000000000003",
            CHANNEL = "200000000000000001", OTHER = "200000000000000002", ROLE = "500000000000000001", ROLE2 = "500000000000000002";

    /** Discord: the messages that exist, by ID, with their channel. */
    static final class Channels implements DealBoard.Discord {
        final Map<String, String> live = new LinkedHashMap<>();
        final Set<String> brokenChannels = new HashSet<>();
        boolean ready = true;
        int next = 1;
        @Override public boolean ready() { return ready; }
        @Override public DealBoard.Result post(String guild, String channel, MessageCreateData message) {
            if (brokenChannels.contains(channel)) return DealBoard.Result.failed("I can't post in that channel");
            String id = "30000000000000000" + next++;
            live.put(id, channel);
            return DealBoard.Result.ok(id);
        }
        @Override public DealBoard.Result edit(String guild, String channel, String messageId, MessageEditData message) {
            if (brokenChannels.contains(channel)) return DealBoard.Result.failed("Discord refused the edit");
            return live.containsKey(messageId) ? DealBoard.Result.edited() : DealBoard.Result.missing();
        }
        @Override public void delete(String guild, String channel, String messageId) { live.remove(messageId); }
        List<String> in(String channel) { return live.entrySet().stream().filter(e -> e.getValue().equals(channel)).map(Map.Entry::getKey).toList(); }
    }

    LocalReplicaSet replica;
    MongoDatabase db;
    DealRepository repository;
    final Channels discord = new Channels();
    Instant now = Instant.parse("2026-12-06T12:00:00Z");
    DealSnapshot fresh, stale;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }
    @BeforeEach void setUp() throws Exception {
        db = replica.client.getDatabase("boards_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new DealRepository(db);
        repository.installIndexes();
        var fixture = DealFixtures.snapshot();
        fresh = new DealSnapshot(fixture.deals(), now, fixture.rowsSeen());
        stale = new DealSnapshot(fixture.deals(), now.minus(Duration.ofHours(30)), fixture.rowsSeen());
        discord.live.clear(); discord.brokenChannels.clear(); discord.ready = true;
    }

    DealBoard boards() { return new DealBoard(repository, discord, Clock.fixed(now, ZoneOffset.UTC), Duration.ZERO); }

    static DealRepository.Ping ping(String role, Set<DealStore> stores, int hours) { return new DealRepository.Ping(Optional.ofNullable(role), stores, hours); }

    /** What DealBoardSetup.save does: write the settings, then the board update on the deals thread. */
    DealBoard.Action save(String channel, DealRepository.Ping ping, DealRepository.Style style, DealSnapshot snapshot) {
        repository.setBoard(GUILD, channel, ping, style, ADMIN, now);
        return boards().changed(GUILD, snapshot);
    }

    String boardMessage() { return repository.board(GUILD).orElseThrow().messageId().orElseThrow(); }

    /** A board, posted and live in CHANNEL. */
    String aLiveBoard() {
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertEquals(1, discord.in(CHANNEL).size());
        return boardMessage();
    }

    // ---- Changes that keep the channel and the mode: the board is edited, never deleted ---------------------------

    @Test void aNewPingRoleEditsTheBoardInPlace() {
        String id = aLiveBoard();
        save(CHANNEL, ping(ROLE2, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertEquals(List.of(id), discord.in(CHANNEL));
        assertEquals(id, boardMessage());
    }

    @Test void noPingRoleEditsTheBoardInPlace() {
        String id = aLiveBoard();
        save(CHANNEL, ping(null, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertEquals(List.of(id), discord.in(CHANNEL));
    }

    @Test void otherLaunchersAndCooldownEditTheBoardInPlace() {
        String id = aLiveBoard();
        save(CHANNEL, ping(ROLE, Set.of(DealStore.STEAM), 6), DealRepository.Style.BOARD, fresh);
        save(CHANNEL, ping(ROLE, Set.of(DealStore.GOG, DealStore.XBOX), 12), DealRepository.Style.BOARD, fresh);
        assertEquals(List.of(id), discord.in(CHANNEL));
    }

    @Test void aSettingsChangeWhileTheDealsAreStaleLeavesTheBoardUp() {
        String id = aLiveBoard();
        save(CHANNEL, ping(ROLE2, Set.of(DealStore.STEAM), 6), DealRepository.Style.BOARD, stale);
        assertEquals(List.of(id), discord.in(CHANNEL));
    }

    // ---- A new channel ------------------------------------------------------------------------------------------

    @Test void aNewChannelPostsThereThenRemovesTheOldBoard() {
        aLiveBoard();
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertEquals(List.of(), discord.in(CHANNEL));
        assertEquals(1, discord.in(OTHER).size());
        assertEquals(discord.in(OTHER).getFirst(), boardMessage());
    }

    @Test void aNewChannelWhileTheDealsAreStaleKeepsTheOldBoardUntilTheNewOneIsPosted() {
        String old = aLiveBoard();
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, stale);
        assertEquals(List.of(old), discord.in(CHANNEL), "nothing could be posted yet: the old board stays");
        boards().updateAll(fresh);
        assertEquals(List.of(), discord.in(CHANNEL), "the new board is up: the old one goes");
        assertEquals(1, discord.in(OTHER).size());
    }

    @Test void aNewChannelWhileDiscordIsDisconnectedKeepsTheOldBoard() {
        String old = aLiveBoard();
        discord.ready = false;
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertEquals(List.of(old), discord.in(CHANNEL));
        discord.ready = true;
        boards().updateAll(fresh);
        assertEquals(List.of(), discord.in(CHANNEL));
        assertEquals(1, discord.in(OTHER).size());
    }

    @Test void aNewChannelTheBotCantPostInKeepsTheOldBoard() {
        String old = aLiveBoard();
        discord.brokenChannels.add(OTHER);
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertEquals(List.of(old), discord.in(CHANNEL));
    }

    @Test void movingTwiceBeforeAnyPostStillRemovesTheFirstBoard() {
        String old = aLiveBoard();
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, stale);
        save("200000000000000003", ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, stale);
        assertEquals(List.of(old), discord.in(CHANNEL));
        boards().updateAll(fresh);
        assertEquals(List.of(), discord.in(CHANNEL));
        assertEquals(1, discord.in("200000000000000003").size());
    }

    @Test void movingBackBeforeAnyPostKeepsTheOriginalBoard() {
        String old = aLiveBoard();
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, stale);
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        boards().updateAll(fresh);
        assertEquals(1, discord.in(CHANNEL).size(), "one board in the original channel, never two");
        assertEquals(List.of(), discord.in(OTHER));
        assertTrue(discord.live.containsKey(boardMessage()));
        assertTrue(old.equals(boardMessage()) || !discord.live.containsKey(old));
    }

    // ---- Mode -----------------------------------------------------------------------------------------------------

    @Test void switchingToPostsPostsFirstThenRemovesTheBoard() {
        aLiveBoard();
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.POSTS, fresh);
        var left = discord.in(CHANNEL);
        assertEquals(1, left.size(), "the first post replaces the board");
        assertEquals(left.getFirst(), boardMessage());
    }

    @Test void switchingToPostsWhileTheDealsAreStaleKeepsTheBoardUntilTheFirstPost() {
        String old = aLiveBoard();
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.POSTS, stale);
        assertEquals(List.of(old), discord.in(CHANNEL));
        boards().updateAll(fresh);
        assertFalse(discord.live.containsKey(old));
        assertEquals(1, discord.in(CHANNEL).size());
    }

    @Test void switchingBackToABoardKeepsThePosts() {
        aLiveBoard();
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.POSTS, fresh);
        String post = discord.in(CHANNEL).getFirst();
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, fresh);
        assertTrue(discord.live.containsKey(post), "posts are never deleted");
        assertEquals(2, discord.in(CHANNEL).size());
    }

    // ---- New games: the repost ---------------------------------------------------------------------------------------

    @Test void aRepostThatFailsKeepsTheBoardUp() {
        String old = aLiveBoard();
        var deals = new ArrayList<>(fresh.deals());
        var deal = DealFixtures.deal("steam:900001", DealStore.STEAM, 9, 1999);
        deals.addFirst(new Deal(deal.id(), DealStore.STEAM, "New Game", deal.link(), 9, 1999, 99, 100, 10000000, Optional.empty()));
        discord.brokenChannels.add(CHANNEL);
        boards().updateAll(new DealSnapshot(deals, now, fresh.rowsSeen()));
        assertTrue(discord.live.containsKey(old), "the repost failed: the board must not be gone");
        discord.brokenChannels.clear();
        boards().updateAll(new DealSnapshot(deals, now, fresh.rowsSeen()));
        assertEquals(1, discord.in(CHANNEL).size(), "the next try reposts and removes the old board");
        assertFalse(discord.live.containsKey(old));
    }

    // ---- Turning off ----------------------------------------------------------------------------------------------

    @Test void turningOffRemovesTheBoardAndOneAMoveHadNotYetReplaced() {
        String old = aLiveBoard();
        save(OTHER, ping(ROLE, Set.of(), 24), DealRepository.Style.BOARD, stale);
        var before = repository.turnOff(GUILD, ADMIN, now).orElseThrow();
        assertEquals(List.of(new DealRepository.OldMessage(CHANNEL, old)), before.boardMessages(), "setup removes what is still up");
        assertTrue(repository.board(GUILD).orElseThrow().replaces().isEmpty());
    }

    @Test void turningOffAPostsBoardRemovesNoPost() {
        aLiveBoard();
        save(CHANNEL, ping(ROLE, Set.of(), 24), DealRepository.Style.POSTS, fresh);
        assertEquals(List.of(), repository.turnOff(GUILD, ADMIN, now).orElseThrow().boardMessages());
    }
}
