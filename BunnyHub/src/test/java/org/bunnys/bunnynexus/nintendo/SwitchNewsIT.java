package org.bunnys.bunnynexus.nintendo;

import com.mongodb.client.MongoDatabase;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bson.Document;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.*;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real MongoDB: Switch news from a Nintendo Life tip to the owner's card, approval, delivery and undo. Their headline
 * appears only on the review card; what is stored and posted is ours.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SwitchNewsIT {
    static final String HEADLINE = "Kirby's Dream Land And Wario Land Join Switch Online's Game Boy Library";
    static final String DESCRIPTION = "A secret sentence from the article that must never be stored or posted.";
    final Instant now = Instant.parse("2026-12-05T12:00:00Z");
    LocalReplicaSet replica;
    MongoDatabase db;
    SwitchNewsStore store;
    List<NintendoLifeFeed.Tip> tips;
    final List<MessageCreateData> reviewCards = new ArrayList<>(), posts = new ArrayList<>();
    final List<String> deleted = new ArrayList<>(), dmItems = new ArrayList<>();
    final List<Subscription> channels = new ArrayList<>();
    int commits, rollbacks;
    boolean reviewWorks;
    SwitchNews news;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void fresh() {
        db = replica.client.getDatabase("switch_it_" + UUID.randomUUID().toString().replace("-", ""));
        store = new SwitchNewsStore(db);
        store.installIndexes();
        tips = new ArrayList<>(List.of(tip("guid-1", HEADLINE)));
        reviewCards.clear(); posts.clear(); deleted.clear(); dmItems.clear(); channels.clear();
        channels.add(new Subscription("100000000000000001", "200000000000000001", FreebieStore.SWITCH_NEWS, Optional.of("300000000000000001")));
        commits = rollbacks = 0;
        reviewWorks = true;
        news = new SwitchNews(new SwitchNews.Feed() {
            @Override public Optional<List<NintendoLifeFeed.Tip>> read() { return Optional.of(List.copyOf(tips)); }
            @Override public void commit() { commits++; }
            @Override public void rollback() { rollbacks++; }
        }, store, card -> reviewWorks && reviewCards.add(card), new SwitchNews.Discord() {
            @Override public boolean ready() { return true; }
            @Override public SwitchNews.Result send(String guild, String channel, MessageCreateData m) { posts.add(m); return SwitchNews.Result.sent("m" + posts.size()); }
            @Override public void delete(String guild, String channel, String message) { deleted.add(guild + "/" + channel + "/" + message); }
        }, (item, at) -> dmItems.add(item.id()), f -> f == FreebieStore.SWITCH_NEWS ? List.copyOf(channels) : List.of(), () -> false, SwitchNews.Health.NONE);
    }

    NintendoLifeFeed.Tip tip(String guid, String headline) {
        return new NintendoLifeFeed.Tip(guid, URI.create("https://www.nintendolife.com/news/2026/12/" + guid), headline, DESCRIPTION, now.minus(Duration.ofHours(1)));
    }

    static String text(MessageCreateData m) { return m.toData().toString(); }

    String only() { return store.inState(SwitchNewsStore.State.REVIEW).getFirst().id(); }

    @Test void theHeadlineIsOnlyOnTheReviewCardAndNeverStored() {
        news.run(now);
        assertEquals(1, reviewCards.size());
        String card = text(reviewCards.getFirst());
        assertTrue(card.contains("Nintendo Life headline (not posted)"), card);
        assertTrue(card.contains("Kirby") && card.contains("Wario Land Join"), "the owner sees their headline");
        assertFalse(card.contains("secret sentence"), "never their description");
        Document raw = db.getCollection(SwitchNewsStore.ITEMS).find().first();
        assertEquals(Set.of("_id", "guid", "link", "type", "games", "proposedTitle", "proposedLabel", "until", "published", "foundAt",
                "expiresAt", "state", "changed", "auto", "delivered", "failures"), raw.keySet());
        String stored = raw.toJson();
        assertFalse(stored.contains("Join Switch Online") || stored.contains("secret sentence"), stored);
        assertEquals("Switch Online adds Kirby's Dream Land and Wario Land", raw.getString("proposedTitle"));
        assertEquals(1, commits);
        news.run(now.plusSeconds(900));
        assertEquals(1, reviewCards.size(), "the same story is one item");
        assertTrue(posts.isEmpty() && dmItems.isEmpty(), "nothing is posted before the owner approves");
    }

    @Test void aCardThatCannotBePostedIsReadAgain() {
        reviewWorks = false;
        news.run(now);
        assertEquals(0, db.getCollection(SwitchNewsStore.ITEMS).countDocuments());
        assertEquals(1, rollbacks);
        reviewWorks = true;
        news.run(now);
        assertEquals(1, db.getCollection(SwitchNewsStore.ITEMS).countDocuments());
    }

    @Test void approvedNewsIsPostedWithOurTextAndASourceLinkOnce() {
        news.run(now);
        String id = only();
        assertFalse(news.approve("owner", id, "Free Game Boy games", "With Switch Online", "", now).done(), "never free for Switch Online");
        var ok = news.approve("owner", id, "Switch Online adds Kirby's Dream Land and Wario Land", "With Switch Online", "", now);
        assertTrue(ok.done(), ok.text());
        assertFalse(news.approve("owner", id, "x", "y", "", now).done(), "decided once");
        news.deliver(now);
        news.deliver(now.plusSeconds(60));
        assertEquals(1, posts.size(), "one post per channel");
        String post = text(posts.getFirst());
        assertTrue(post.contains("Switch Online adds Kirby's Dream Land and Wario Land"));
        assertTrue(post.contains("Source: Nintendo Life") && post.contains("https://www.nintendolife.com/news/2026/12/guid-1"));
        assertTrue(post.contains("Needs a Nintendo Switch Online membership."));
        assertFalse(post.contains("Join Switch Online") || post.contains("secret sentence") || post.contains("not posted"));
        assertTrue(dmItems.contains(id), "Switch DM followers get it");
        assertEquals(1, store.stats(SwitchNewsRules.Type.NSO).approvedUnchanged());
        assertEquals(List.of(id), store.current(now).stream().map(SwitchNewsStore.Item::id).toList(), "listed on the Console page");
    }

    @Test void anEditedTitleCountsAsChanged() {
        news.run(now);
        assertTrue(news.approve("owner", only(), "Two Game Boy classics join Switch Online", "With Switch Online", "", now).done());
        var stats = store.stats(SwitchNewsRules.Type.NSO);
        assertEquals(1, stats.approved());
        assertEquals(0, stats.approvedUnchanged());
    }

    @Test void rejectedNewsIsNeverPosted() {
        news.run(now);
        assertTrue(news.reject("owner", only(), now).done());
        news.deliver(now);
        assertTrue(posts.isEmpty() && dmItems.isEmpty());
        assertEquals(1, store.stats(SwitchNewsRules.Type.NSO).rejected());
    }

    @Test void theAutoRuleNeedsTwentyDecisionsAt95PercentAndNeverTrialsOrSales() {
        for (int i = 0; i < 19; i++) store.approved(SwitchNewsRules.Type.NSO, true);
        assertTrue(news.setAuto(SwitchNewsRules.Type.NSO, true).startsWith("Not switched on. Needs 20 decisions"));
        store.rejected(SwitchNewsRules.Type.NSO);
        assertTrue(news.setAuto(SwitchNewsRules.Type.NSO, true).startsWith("Automatic posting for"), "19 of 20 unchanged is 95%");
        for (int i = 0; i < 40; i++) { store.approved(SwitchNewsRules.Type.TRIAL, true); store.approved(SwitchNewsRules.Type.SALE, true); }
        assertTrue(news.setAuto(SwitchNewsRules.Type.TRIAL, true).startsWith("Not switched on."));
        assertTrue(news.setAuto(SwitchNewsRules.Type.SALE, true).startsWith("Not switched on."));
        store.approved(SwitchNewsRules.Type.DEMO, true);
        for (int i = 0; i < 3; i++) store.approved(SwitchNewsRules.Type.F2P, false);
        assertFalse(SwitchNews.autoAllowed(SwitchNewsRules.Type.F2P, store.stats(SwitchNewsRules.Type.F2P)));
    }

    @Test void anAutomaticPostWaitsCanBeUndoneAndTwoUndosTurnItOff() {
        for (int i = 0; i < 20; i++) store.approved(SwitchNewsRules.Type.NSO, true);
        news.setAuto(SwitchNewsRules.Type.NSO, true);
        news.run(now);
        var item = store.find(SwitchNewsStore.id("guid-1")).orElseThrow();
        assertTrue(item.auto());
        assertTrue(text(reviewCards.getFirst()).contains("posted automatically"));
        news.deliver(now.plus(Duration.ofMinutes(10)));
        assertTrue(posts.isEmpty(), "held for " + SwitchNews.HOLD);
        news.deliver(now.plus(SwitchNews.HOLD).plusSeconds(1));
        assertEquals(1, posts.size());
        var undo = news.undo("owner", item.id(), now.plus(Duration.ofHours(1)));
        assertTrue(undo.done(), undo.text());
        assertEquals(List.of("100000000000000001/200000000000000001/m1"), deleted);
        assertTrue(store.stats(SwitchNewsRules.Type.NSO).autoOn(), "one undo keeps it on");

        tips.add(tip("guid-2", "Wario Blast Joins Switch Online's Game Boy Library"));
        news.run(now.plus(Duration.ofHours(2)));
        var second = store.find(SwitchNewsStore.id("guid-2")).orElseThrow();
        assertTrue(news.undo("owner", second.id(), now.plus(Duration.ofHours(2))).text().contains("is now off"));
        assertFalse(store.stats(SwitchNewsRules.Type.NSO).autoOn());
    }

    @Test void anItemNobodyDecidedExpires() {
        news.run(now);
        news.run(now.plus(Duration.ofDays(15)));
        assertEquals(1, store.stats(SwitchNewsRules.Type.NSO).expired());
        assertTrue(store.inState(SwitchNewsStore.State.REVIEW).isEmpty());
    }
}
