package org.bunnys.bunnynexus.freebies;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoBulkWriteException;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.*;
import org.bson.Document;
import org.bson.conversions.Bson;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Offer, delivery, notice and control persistence. Every state change is a single-document conditional update,
 * so a double click, a second bot process or a crash-and-restart cannot bypass the owner's approval.
 * Discord delivery uses leases and duplicate mitigation, not an exactly-once guarantee.
 * Server settings live in {@link FreebieSubscriptions}.
 */
public final class FreebieRepository {
    public static final String OFFERS = "FreebieOffers", DELIVERIES = "FreebieDeliveries",
            NOTICES = "FreebieNotices", CONTROL = "FreebieControl";
    private static final int INSERT_BATCH = 500;

    public enum DeliveryState { PENDING, SENDING, SENT, FAILED, BLOCKED, CANCELLED }
    /** {@code catchUp}: planned for a channel that subscribed later; claimed only after fresh first posts. */
    /**
     * {@code announcementKey}: the page key of the row, which then posts through an announcement page (see
     * {@link FreebieAnnouncementStore}): its {@code dropKey} when it has one, else the older release/offer key.
     */
    public record Claimed(String id, String offerId, String guildId, String channelId, Optional<String> roleId,
                          int attempts, boolean verifyFirst, String token, boolean catchUp, Optional<String> announcementKey) {
        public Claimed {
            Objects.requireNonNull(announcementKey);
        }
        public Claimed(String id, String offerId, String guildId, String channelId, Optional<String> roleId,
                       int attempts, boolean verifyFirst, String token, boolean catchUp) {
            this(id, offerId, guildId, channelId, roleId, attempts, verifyFirst, token, catchUp, Optional.empty());
        }
        public Claimed(String id, String offerId, String guildId, String channelId, Optional<String> roleId,
                       int attempts, boolean verifyFirst, String token) {
            this(id, offerId, guildId, channelId, roleId, attempts, verifyFirst, token, false);
        }
    }
    public record Counts(long sent, long failed, long cancelled, long open) {}
    public record FailedDelivery(String guildId, String channelId, FreebieFailure reason, boolean serverNotified) {}
    public record Overview(long pendingReviews, long sending, long queuedDeliveries, long retrying) {}

    private final MongoCollection<Document> offers, deliveries, notices, control;
    private final FreebieSourceStore sources;
    FreebieSourceStore sources() { return sources; }
    private final FreebieSummaryStore summaries;
    private final FreebieHealth health;
    private final FreebieNoticeStore noticeStore;
    FreebieNoticeStore notices() { return noticeStore; }
    private final FreebieReviewStore reviews;
    FreebieHealth health() { return health; }
    FreebieReviewStore reviews() { return reviews; }
    FreebieSummaryStore summaries() { return summaries; }
    private final FreebieDeliveryStore deliveryStore;
    FreebieDeliveryStore deliveries() { return deliveryStore; }
    private final FreebieRetention retention;
    FreebieRetention retention() { return retention; }
    private final FreebieLifecycleStore lifecycle;
    FreebieLifecycleStore lifecycle() { return lifecycle; }
    private final FreebieDmSubscribers dmSubscribers;
    FreebieDmSubscribers dmSubscribers() { return dmSubscribers; }
    private final FreebieDmJobs dmJobs;
    FreebieDmJobs dmJobs() { return dmJobs; }
    private final FreebieDmNews.Store dmNews;
    FreebieDmNews.Store dmNews() { return dmNews; }
    private final FreebieAnnouncementStore announcements;
    FreebieAnnouncementStore announcements() { return announcements; }
    private final FreebiePublicationStore publications;
    FreebiePublicationStore publications() { return publications; }
    MongoCollection<Document> offerCollection() { return offers; }
    private final FreebieRoutes routes;
    private final FreebieReleases releases;
    private final FreebieBroadcastStore broadcasts;
    private final FreebieDrops drops;
    /** Empty: new rows use the per-game path (rollback, and the default until the system configures drops). */
    private volatile Optional<Duration> dropWindow = Optional.empty();
    FreebieDrops drops() { return drops; }
    private final FreebiePings pings;
    private final FreebieRepeats repeats;
    /** The per-channel ping budget; its cooldown is set by the system from FREEBIE_PING_COOLDOWN_MINUTES. */
    FreebiePings pings() { return pings; }
    /** New first posts are collected into per-channel drops of this length; empty is the per-game rollback. */
    void dropWindow(Optional<Duration> window) { dropWindow = Objects.requireNonNull(window); }
    Optional<Duration> dropWindow() { return dropWindow; }
    /** Owner announcements to every subscribed server. */
    FreebieBroadcastStore broadcasts() { return broadcasts; }
    /** Release approval snapshots: the authority for release-keyed sends. */
    FreebieReleases releases() { return releases; }
    /** Delivery routes, announcement rows and release groups. */
    FreebieRoutes routes() { return routes; }

    public FreebieRepository(MongoDatabase db) {
        offers = db.getCollection(OFFERS); deliveries = db.getCollection(DELIVERIES);
        sources = new FreebieSourceStore(offers, db.getCollection(FreebieSourceStore.LOCKS));
        notices = db.getCollection(NOTICES); control = db.getCollection(CONTROL);
        summaries = new FreebieSummaryStore(offers);
        reviews = new FreebieReviewStore(offers);
        health = new FreebieHealth(db);
        noticeStore = new FreebieNoticeStore(notices, deliveries);
        deliveryStore = new FreebieDeliveryStore(deliveries);
        retention = new FreebieRetention(db);
        lifecycle = new FreebieLifecycleStore(db);
        dmSubscribers = new FreebieDmSubscribers(db);
        dmJobs = new FreebieDmJobs(db);
        dmNews = new FreebieDmNews.Store(db);
        announcements = new FreebieAnnouncementStore(db);
        publications = new FreebiePublicationStore(db);
        routes = new FreebieRoutes(offers, deliveries);
        releases = new FreebieReleases(db);
        broadcasts = new FreebieBroadcastStore(db);
        drops = new FreebieDrops(db);
        pings = new FreebiePings(db);
        repeats = new FreebieRepeats(db);
    }

    public void installIndexes() {
        sources.installIndexes();
        summaries.installIndexes();
        health.installIndexes();
        noticeStore.installIndexes();
        deliveryStore.installIndexes();
        retention.installIndexes();
        lifecycle.installIndexes();
        dmSubscribers.installIndexes();
        dmJobs.installIndexes();
        announcements.installIndexes();
        publications.installIndexes();
        releases.installIndexes();
        broadcasts.installIndexes();
        repeats.installIndexes();
        deliveries.createIndex(Indexes.ascending("announcementKey", "channelId", "state"), new IndexOptions().name("delivery_announcement").sparse(true));
        deliveries.createIndex(Indexes.ascending("dropKey", "channelId", "state"), new IndexOptions().name("delivery_drop").sparse(true));
        offers.createIndex(Indexes.ascending("state", "reviewMessageId"), new IndexOptions().name("offer_state"));
        offers.createIndex(Indexes.ascending("publicId"), new IndexOptions().name("offer_public_id").unique(true)
                .partialFilterExpression(exists("publicId")));
        // Only offers whose card was ever corrected: housekeeping's correction check (every 30 s) scans these instead
        // of every stored offer.
        offers.createIndex(Indexes.ascending("cardRevision"), new IndexOptions().name("offer_card_revision")
                .partialFilterExpression(exists("cardRevision")));
        deliveries.createIndex(Indexes.ascending("state", "nextAttemptAt"), new IndexOptions().name("delivery_due"));
        deliveries.createIndex(Indexes.ascending("state", "leaseUntil"), new IndexOptions().name("delivery_lease"));
        deliveries.createIndex(Indexes.ascending("offerId", "state"), new IndexOptions().name("delivery_offer"));
    }

    // ---------------------------------------------------------------- offers

    /** True only for the call that first records this giveaway. */
    public boolean recordSeen(GamerPowerIntake.Candidate candidate, Instant now) {
        return recordSeen(FreebieFeed.Candidate.from(candidate), now);
    }
    boolean recordSeen(FreebieFeed.Candidate candidate, Instant now) { return sources.record(candidate, now); }
    List<FreebieOffer> markMissing(FreebieFeed.Provider provider, Set<String> presentIds) {
        if (!sources.backfill()) throw new IllegalStateException("Source identity migration is still running");
        return sources.missing(provider, presentIds);
    }

    /**
     * After a complete GamerPower feed, count consecutive polls in which its live offers were absent. The second miss marks it
     * gone (ended) and returns it once, so callers can close its review or stop its sends.
     */
    public List<FreebieOffer> markMissing(Set<String> presentIds) {
        return markMissing(FreebieFeed.Provider.GAMERPOWER, presentIds);
    }

    /** Whether this provider identity is already reserved on some offer (including tombstones). */
    boolean knows(String identity) { return offers.countDocuments(eq("sourceAliases", identity)) > 0; }
    // ------------------------------------------------------------------ direct claim links (see GamerPowerLinks)

    static final int MAX_CLAIM_LINK_ATTEMPTS = 3;
    private static final Bson GAMERPOWER_CLAIM = regex("claimUrl", "^https://www\\.gamerpower\\.com/open/");

    /** Live offers whose claim button still goes through GamerPower and may be tried again, newest first. */
    List<FreebieOffer> unresolvedClaimLinks(int limit) {
        return offers.find(and(GAMERPOWER_CLAIM, in("state", "PENDING", "APPROVED", "COMPLETED"), ne("gone", true),
                        or(exists("claimLinkAttempts", false), lt("claimLinkAttempts", MAX_CLAIM_LINK_ATTEMPTS))))
                .sort(Sorts.descending("discoveredAt")).limit(limit).map(FreebieOffer::read).into(new ArrayList<>());
    }

    /** The store link replaces GamerPower's; the original is kept for reference. Only ever replaces a GamerPower link. */
    void claimLinkResolved(String offerId, java.net.URI store, Instant now) {
        var offer = offers.find(and(eq("_id", offerId), GAMERPOWER_CLAIM)).first();
        if (offer == null) return;
        List<Bson> changes = new ArrayList<>(List.of(set("claimUrl", store.toASCIIString()),
                set("gamerPowerClaimUrl", offer.getString("claimUrl")), inc("claimLinkAttempts", 1),
                set("claimLinkResolvedAt", Date.from(now))));
        // An official Epic product page is a verified storefront identity: a later Epic report of the same giveaway
        // merges with this offer instead of being held (FreebieSourceStore.verifiedMatch).
        if (offer.getString("productSlug") == null) EpicLinks.productSlug(store).ifPresent(slug -> changes.add(set("productSlug", slug)));
        offers.updateOne(and(eq("_id", offerId), GAMERPOWER_CLAIM), combine(changes));
    }

    /** No usable store link this time; after {@link #MAX_CLAIM_LINK_ATTEMPTS} the GamerPower link stays for good. */
    void claimLinkUnresolved(String offerId) {
        offers.updateOne(and(eq("_id", offerId), GAMERPOWER_CLAIM), inc("claimLinkAttempts", 1));
    }

    /** Empty for unknown IDs and for purged offers, whose tombstone only blocks re-discovery. */
    // Both read only FreebieOffer.FIELDS: the offer is all they return, and the rest of the document (regions,
    // evidence, source joins, mobile variants) can be larger than the offer itself. offerDocument() keeps the whole one.
    public Optional<FreebieOffer> offer(String id) {
        return Optional.ofNullable(offers.find(and(eq("_id", id), ne("state", FreebieRetention.PURGED)))
                .projection(Projections.include(FreebieOffer.FIELDS)).first()).map(FreebieOffer::read);
    }

    /** Housekeeping reads up to 200 of these every 30 s per state. */
    public List<FreebieOffer> offersIn(FreebieOffer.State state, int limit) {
        return offers.find(eq("state", state.name())).projection(Projections.include(FreebieOffer.FIELDS))
                .sort(Sorts.ascending("discoveredAt")).limit(limit).map(FreebieOffer::read).into(new ArrayList<>());
    }

    /** Conditional state change; empty when someone else already moved it (double click, other owner, expiry). */
    /**
     * PENDING → APPROVED by an owner. {@code quiet}: the owner chose "Send without ping"; it is saved in the same
     * conditional write, so every post of this game (first posts, catch-up, reminders) leaves out the role mention.
     */
    public Optional<FreebieOffer> approve(String offerId, String actorId, Instant now, boolean quiet) {
        List<Bson> changes = new ArrayList<>(List.of(set("state", FreebieOffer.State.APPROVED.name()), inc("revision", 1L),
                set("updatedAt", Date.from(now)), set("decidedBy", actorId), set("decidedAt", Date.from(now))));
        if (quiet) changes.add(set("quiet", true));
        repeats.forOffer(offerId).ifPresent(r -> changes.add(set("repeat", r.write())));
        return remember(update(and(eq("_id", offerId), eq("state", FreebieOffer.State.PENDING.name())), combine(changes)));
    }

    /** Whether the owner approved this game without a ping. */
    boolean quiet(String offerId) {
        return offers.countDocuments(and(eq("_id", offerId), eq("quiet", true))) == 1;
    }

    public Optional<FreebieOffer> transition(String offerId, FreebieOffer.State from, FreebieOffer.State to,
                                             String actorId, Instant now) {
        List<Bson> changes = new ArrayList<>(List.of(set("state", to.name()), inc("revision", 1L), set("updatedAt", Date.from(now))));
        if (actorId != null) { changes.add(set("decidedBy", actorId)); changes.add(set("decidedAt", Date.from(now))); }
        // Approvals that go through here (auto-send launchers, the legacy single confirmation) are repeats like any other.
        boolean approving = from == FreebieOffer.State.PENDING && to == FreebieOffer.State.APPROVED;
        if (approving) repeats.forOffer(offerId).ifPresent(r -> changes.add(set("repeat", r.write())));
        var moved = update(and(eq("_id", offerId), eq("state", from.name())), combine(changes));
        return approving ? remember(moved) : moved;
    }

    /**
     * Release reconciliation: PENDING to APPROVED only at the revision the owner reviewed, so a game changed after the
     * snapshot (new official details, a review refresh) is never approved by it.
     */
    Optional<FreebieOffer> approveReviewed(String offerId, long revision, String actorId, Instant at, boolean quiet) {
        List<Bson> changes = new ArrayList<>(List.of(set("state", FreebieOffer.State.APPROVED.name()), inc("revision", 1L),
                set("updatedAt", Date.from(at)), set("decidedBy", actorId), set("decidedAt", Date.from(at)), set("approvedByRelease", true)));
        if (quiet) changes.add(set("quiet", true));
        repeats.forOffer(offerId).ifPresent(r -> changes.add(set("repeat", r.write())));
        return remember(update(and(eq("_id", offerId), eq("state", "PENDING"), eq("revision", revision)), combine(changes)));
    }

    /**
     * An approved game goes into the lasting history, so a later giveaway of it reads as a repeat. A failed write is
     * logged and never undoes the approval; the start-up backfill writes it again.
     */
    private Optional<FreebieOffer> remember(Optional<FreebieOffer> approved) {
        approved.ifPresent(o -> {
            try { repeats.record(offerDocument(o.id()).orElse(null)); }
            catch (RuntimeException failure) { org.bunnys.utils.BunnyLog.warning("[Freebies] History not written for " + o.id() + " | " + failure.getMessage()); }
        });
        return approved;
    }

    /** Offers approved before the history existed: see {@link FreebieRepeats#backfill}. */
    int backfillHistory() { return repeats.backfill(5000);
    }

    /** Owner stop: also records {@code stoppedByOwner}, in the same update, so posted cards read "withdrawn". */
    public Optional<FreebieOffer> stopByOwner(String offerId, FreebieOffer.State from, String actorId, Instant now) {
        return update(and(eq("_id", offerId), eq("state", from.name())), combine(set("state", FreebieOffer.State.STOPPED.name()),
                set("stoppedByOwner", true), inc("revision", 1L), set("updatedAt", Date.from(now)),
                set("decidedBy", actorId), set("decidedAt", Date.from(now))));
    }

    boolean stoppedByOwner(String offerId) {
        return offers.countDocuments(and(eq("_id", offerId), eq("stoppedByOwner", true))) == 1;
    }

    /** Owner correction of the auto-detected launcher; only while the offer is still awaiting review. */
    public Optional<FreebieOffer> changeStore(String offerId, FreebieStore store, Instant now) {
        return update(and(eq("_id", offerId), eq("state", "PENDING")),
                combine(set("store", store.id()), set("storeOverridden", true), inc("revision", 1L), set("updatedAt", Date.from(now))));
    }

    private Optional<FreebieOffer> update(Bson filter, Bson change) {
        var doc = offers.findOneAndUpdate(filter, change, new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
        return Optional.ofNullable(doc).map(FreebieOffer::read);
    }

    /** Approved giveaways that are still live, for a channel that subscribed after they were sent. */
    public List<FreebieOffer> liveApproved(FreebieStore store, Instant now) {
        return liveApproved(Optional.of(store), now, 10);
    }

    /**
     * Owner-approved giveaways that are still free, newest first; every launcher when {@code store} is empty.
     * Backs both late-subscriber catch-up and the public {@code /free-games} list, so neither can show a game
     * the owner never approved, rejected or stopped.
     */
    public List<FreebieOffer> liveApproved(Optional<FreebieStore> store, Instant now, int limit) {
        List<Bson> filters = new ArrayList<>(List.of(in("state", "APPROVED", "COMPLETED"), ne("gone", true),
                or(eq("endsAt", null), gt("endsAt", Date.from(now)))));
        store.ifPresent(s -> filters.add(eq("store", s.id())));
        return offers.find(and(filters)).sort(Sorts.descending("discoveredAt")).limit(limit)
                .map(FreebieOffer::read).into(new ArrayList<>());
    }

    /** Fields of {@link #livePublic}: the offer plus the saved facts its card shows. */
    static final List<String> PUBLIC_FACTS = List.of("decidedAt", "epicOffer", "groupKey", "regions", "variants", "reported", "official", "rating",
            "publicId", "goneAt", "repeat");

    /** {@link #liveApproved} with the saved card facts, in one read, for the Bot API. */
    List<PublicOffer> livePublic(Instant now, int limit, boolean checkout) {
        List<String> fields = new ArrayList<>(FreebieOffer.FIELDS);
        fields.addAll(PUBLIC_FACTS);
        return offers.find(and(in("state", "APPROVED", "COMPLETED"), ne("gone", true), or(eq("endsAt", null), gt("endsAt", Date.from(now)))))
                .projection(Projections.include(fields)).sort(Sorts.descending("discoveredAt")).limit(limit)
                .map(d -> publicOffer(d, now, checkout)).into(new ArrayList<>());
    }

    private static PublicOffer publicOffer(Document d, Instant now, boolean checkout) {
        return PublicOffer.of(FreebieOffer.read(d), FreebieFacts.read(d), Optional.ofNullable(d.getDate("decidedAt")).map(Date::toInstant), checkout, now)
                .withPage(Optional.ofNullable(d.getString("publicId")), Optional.ofNullable(d.getDate("goneAt")).map(Date::toInstant));
    }

    /**
     * An owner-approved offer by its public page ID, live or ended, until retention removes it. Never a pending,
     * rejected, expired or owner-stopped one, nor one approved without the owner (no {@code decidedBy}).
     */
    Optional<PublicOffer> publicPage(String publicId, Instant now, boolean checkout) {
        if (!PublicIds.FORMAT.matcher(publicId).matches()) return Optional.empty();
        List<String> fields = new ArrayList<>(FreebieOffer.FIELDS);
        fields.addAll(PUBLIC_FACTS);
        return Optional.ofNullable(offers.find(and(eq("publicId", publicId), in("state", "APPROVED", "COMPLETED"), ne("stoppedByOwner", true),
                        exists("decidedBy"), ne("decidedBy", null))).projection(Projections.include(fields)).first())
                .map(d -> publicOffer(d, now, checkout));
    }

    /**
     * Gives up to {@code limit} approved offers without one a public page ID (contract v6). An ID is set only where none
     * is, so it never changes; a clash with another offer's ID moves on to the next candidate. Returns how many were given.
     */
    int assignPublicIds(int limit) {
        int given = 0;
        for (Document d : offers.find(and(in("state", "APPROVED", "COMPLETED"), exists("publicId", false)))
                .projection(Projections.include("_id")).limit(limit).into(new ArrayList<>())) {
            String id = d.getString("_id");
            for (int attempt = 0; attempt < 20; attempt++) {
                try {
                    if (offers.updateOne(and(eq("_id", id), exists("publicId", false)), set("publicId", PublicIds.candidate(id, attempt))).getModifiedCount() == 1)
                        given++;
                    break;
                } catch (com.mongodb.MongoWriteException clash) {
                    if (clash.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw clash;
                }
            }
        }
        return given;
    }

    /** Giveaways the owner approved (or sent automatically) found since {@code since}, newest first. Projected to what ads count. */
    public List<FreebieOffer> givenAwaySince(Instant since, int limit) {
        return offers.find(and(in("state", "APPROVED", "COMPLETED", "EXPIRED"), gte("discoveredAt", Date.from(since))))
                .sort(Sorts.descending("discoveredAt")).limit(limit).map(FreebieOffer::read).into(new ArrayList<>());
    }

    /** The raw offer document, for enrichment facts; empty for unknown and purged offers. */
    Optional<Document> offerDocument(String id) {
        return Optional.ofNullable(offers.find(and(eq("_id", id), ne("state", FreebieRetention.PURGED))).first());
    }

    /**
     * The saved card facts. A game still awaiting review has no saved {@code repeat} yet: it is looked up here, so the
     * owner's review card shows "Repeated Free Game" before approving.
     */
    FreebieFacts facts(String id) {
        return offerDocument(id).map(d -> {
            if (!"PENDING".equals(d.getString("state")) || d.get("repeat") != null) return FreebieFacts.read(d);
            var r = repeats.forOffer(id);
            return FreebieFacts.read(r.isPresent() ? new Document(d).append("repeat", r.get().write()) : d);
        }).orElse(FreebieFacts.NONE);
    }

    /** Fields of {@link #offerStatus}: enough to decide eligibility and the "Send without ping" choice. */
    static final List<String> STATUS_FIELDS = List.of("_id", "state", "endsAt", "gone", "quiet");

    /**
     * An offer's eligibility fields only (no description, art, regions or evidence). One read instead of a full offer
     * read plus a {@link #quiet} count, for the peers a drop page considers. Purged offers read as absent.
     */
    Optional<Document> offerStatus(String id) {
        return Optional.ofNullable(offers.find(and(eq("_id", id), ne("state", FreebieRetention.PURGED)))
                .projection(Projections.include(STATUS_FIELDS)).first());
    }

    /** {@link FreebieAnnouncementSender#eligible} for an {@link #offerStatus} document: approved or completed, not ended. */
    static boolean eligible(Document status, Instant now) {
        if (status == null) return false;
        String state = status.getString("state");
        if (!FreebieOffer.State.APPROVED.name().equals(state) && !FreebieOffer.State.COMPLETED.name().equals(state)) return false;
        if (status.getBoolean("gone", false)) return false;
        Date end = status.getDate("endsAt");
        return end == null || now.isBefore(end.toInstant());
    }

    /** Whether the owner approved this game without a ping, from an offer or {@link #offerStatus} document. */
    static boolean quiet(Document offer) { return offer.getBoolean("quiet", false); }

    /** Several fan-outs of one offer may race; the recorded plan size never shrinks. */
    public void setFanoutDone(String offerId, int planned) {
        offers.updateOne(eq("_id", offerId), combine(set("fanoutDone", true), max("plannedDeliveries", planned)));
    }

    // ---------------------------------------------------------------- global control

    /**
     * Global kill switch for sending (discovery and reviews continue). Survives restarts. Always read from the
     * database: this is the final check before a REST submission, so a pause written by another process counts.
     */
    public boolean sendingPaused() {
        var doc = control.find(eq("_id", "global")).first();
        return doc != null && doc.getBoolean("paused", false);
    }

    /** This process's copy of the kill switch; null until first read. Written under {@code pauseLock}. */
    private volatile Boolean pausedCopy;
    private long pauseWrites; // Guarded by pauseLock.
    private final Object pauseLock = new Object();

    /**
     * The kill switch without a database round trip, for the sender's tick. {@link #setSendingPaused} updates it at
     * once; a value written by another process arrives with the next {@link #refreshSendingPaused} (housekeeping).
     */
    boolean sendingPausedCached() {
        Boolean copy = pausedCopy;
        return copy != null ? copy : refreshSendingPaused();
    }

    /** Re-reads the kill switch from the database into this process's copy. */
    boolean refreshSendingPaused() {
        long seen;
        synchronized (pauseLock) { seen = pauseWrites; }
        boolean stored = sendingPaused();
        synchronized (pauseLock) {
            // A local change during the read is newer than what was read.
            if (seen == pauseWrites) pausedCopy = stored;
            return pausedCopy;
        }
    }

    public void setSendingPaused(boolean paused, String actorId, Instant now) {
        control.updateOne(eq("_id", "global"), combine(set("paused", paused), set("updatedBy", actorId), set("updatedAt", Date.from(now))),
                new UpdateOptions().upsert(true));
        synchronized (pauseLock) { pauseWrites++; pausedCopy = paused; }
    }

    /** The week of the last "Free next week" card posted for the owners (see {@link FreebieUpcoming#key}). */
    Optional<String> upcomingPosted() {
        return Optional.ofNullable(control.find(eq("_id", "upcoming")).first()).map(d -> d.getString("week"));
    }

    void upcomingPosted(String week, Instant now) {
        control.updateOne(eq("_id", "upcoming"), combine(set("week", week), set("postedAt", Date.from(now))), new UpdateOptions().upsert(true));
    }

    public Overview overview() {
        return new Overview(offers.countDocuments(eq("state", "PENDING")), offers.countDocuments(eq("state", "APPROVED")),
                deliveries.countDocuments(in("state", "PENDING", "SENDING", "BLOCKED")),
                deliveries.countDocuments(and(eq("state", "PENDING"), gt("attempts", 0))));
    }

    // ---------------------------------------------------------------- deliveries

    /**
     * Idempotent: one delivery per offer+channel, so a crashed/retried fan-out never creates duplicates. With drops on,
     * each row joins its channel's open drop window ({@link FreebieDrops}) and waits for the window's end.
     */
    public int planDeliveries(FreebieOffer offer, Iterable<FreebieSubscriptions.Subscription> audience, Instant now) {
        return plan(offer, audience, now).planned();
    }

    /** {@code due}: the latest time a planned row waits for (its drop's end), so the sender can be woken right then. */
    record Plan(int planned, Instant due) {}

    /**
     * Games of one Epic release are approved in the same housekeeping pass, so a release row needs only a short window
     * ({@link #RELEASE_WINDOW}) to share the post. A release game planned after its channel already has a post (or a
     * queued drop) for that release joins that drop instead of opening a new one: it is added to the weekly post silently
     * rather than posted (and possibly pinged) again.
     */
    Plan plan(FreebieOffer offer, Iterable<FreebieSubscriptions.Subscription> audience, Instant now) {
        int planned = 0;
        Instant due = now;
        List<Document> batch = new ArrayList<>();
        var key = routes.announcementKey(offer.id());
        boolean release = key.filter(k -> k.startsWith("epic|")).isPresent();
        var window = dropWindow.map(w -> release && w.compareTo(RELEASE_WINDOW) > 0 ? RELEASE_WINDOW : w);
        Map<String, String> earlier = window.isPresent() && release ? releaseDrops(key.get(), offer.id()) : Map.of();
        Map<String, Instant> openUntil = earlier.isEmpty() ? Map.of() : drops.openUntil(earlier.values(), now);
        Map<String, FreebieDrops.Window> opened = new HashMap<>();
        for (var subscription : audience) {
            var row = withKey(delivery(offer, subscription, false, now), key, now);
            if (offer.dlc()) {
                inDrop(row, FreebieDrops.dlcKey(subscription.channelId(), now), now.plus(window.orElse(ASSEMBLY)));
            } else if (window.isPresent()) {
                String joined = earlier.get(subscription.channelId());
                if (joined != null) {
                    // Still collecting: wait with the others. Already posted (or being posted): join it now.
                    Instant at = openUntil.getOrDefault(joined, now.plus(ASSEMBLY));
                    inDrop(row, joined, at);
                } else {
                    // A replayed fan-out may open a window without inserting anything; a later game then just joins it.
                    var drop = opened.computeIfAbsent(subscription.channelId(), channel -> drops.open(channel, window.get(), now));
                    inDrop(row, drop.key(), drop.until());
                }
            }
            Instant rowDue = row.getDate("nextAttemptAt").toInstant();
            if (rowDue.isAfter(due)) due = rowDue;
            batch.add(row);
            if (batch.size() == INSERT_BATCH) { planned += insertIgnoringDuplicates(batch); batch.clear(); }
        }
        if (!batch.isEmpty()) planned += insertIgnoringDuplicates(batch);
        return new Plan(planned, due);
    }

    /** How long an Epic release's drop collects its games; later games of the release join the post silently. */
    static final Duration RELEASE_WINDOW = Duration.ofSeconds(20);

    /** Channel → the drop already holding another game of this release there (first post or catch-up). */
    private Map<String, String> releaseDrops(String releaseKey, String offerId) {
        Map<String, String> found = new HashMap<>();
        for (Document d : deliveries.find(and(eq("announcementKey", releaseKey), exists("dropKey", true), ne("offerId", offerId)))
                .projection(new Document("channelId", 1).append("dropKey", 1)))
            found.putIfAbsent(d.getString("channelId"), d.getString("dropKey"));
        return found;
    }

    /** Catch-up for one channel; false when it already has (or had) a delivery for this offer. */
    public boolean planDelivery(FreebieOffer offer, FreebieSubscriptions.Subscription subscription, Instant now) {
        Optional<String> drop = dropWindow.isPresent() ? Optional.of(FreebieDrops.catchUpKey(subscription.channelId(), now)) : Optional.empty();
        boolean planned = planDelivery(offer, subscription, drop, now);
        drop.ifPresent(k -> releaseDrop(k, now)); // A batch of one is complete at once.
        return planned;
    }

    /**
     * Catch-up for one channel as part of a batch: every row of one request shares {@code dropKey}, so the batch is one
     * message without a ping. Empty key: the per-game rollback.
     */
    boolean planDelivery(FreebieOffer offer, FreebieSubscriptions.Subscription subscription, Optional<String> dropKey, Instant now) {
        var row = withKey(delivery(offer, subscription, true, now), routes.announcementKey(offer.id()), now);
        dropKey.ifPresent(k -> inDrop(row, k, FreebieDrops.isCatchUp(k) ? now.plus(FreebieDrops.CATCH_UP_HOLD) : now));
        return insertIgnoringDuplicates(List.of(row)) == 1;
    }

    /** A catch-up request finished inserting: its held rows become due together. One multi-row write, idempotent. */
    long releaseDrop(String dropKey, Instant now) {
        return deliveries.updateMany(and(eq("dropKey", dropKey), eq("state", "PENDING"), gt("nextAttemptAt", Date.from(now))),
                set("nextAttemptAt", Date.from(now))).getModifiedCount();
    }

    private static void inDrop(Document row, String dropKey, Instant due) {
        row.append("dropKey", dropKey);
        row.put("nextAttemptAt", Date.from(due));
    }

    /** Group members wait a few seconds so games approved together share one first post and one ping. */
    static final Duration ASSEMBLY = Duration.ofSeconds(10);

    private static Document withKey(Document row, Optional<String> key, Instant now) {
        key.ifPresent(k -> {
            row.append("announcementKey", k);
            if (k.startsWith("epic|")) row.put("nextAttemptAt", Date.from(now.plus(ASSEMBLY)));
        });
        return row;
    }

    private static Document delivery(FreebieOffer offer, FreebieSubscriptions.Subscription s, boolean catchUp, Instant now) {
        var doc = new Document("_id", offer.id() + "|" + s.channelId()).append("schemaVersion", 1).append("offerId", offer.id())
                .append("guildId", s.guildId()).append("channelId", s.channelId()).append("roleId", s.roleId().orElse(null))
                .append("state", DeliveryState.PENDING.name()).append("attempts", 0).append("verifyFirst", false);
        if (catchUp) doc.append("catchUp", true);
        return doc.append("nextAttemptAt", Date.from(now)).append("createdAt", Date.from(now));
    }

    private int insertIgnoringDuplicates(List<Document> batch) {
        try {
            return deliveries.insertMany(batch, new InsertManyOptions().ordered(false)).getInsertedIds().size();
        } catch (MongoBulkWriteException partial) {
            if (partial.getWriteErrors().stream().anyMatch(e -> ErrorCategory.fromErrorCode(e.getCode()) != ErrorCategory.DUPLICATE_KEY))
                throw partial;
            return batch.size() - partial.getWriteErrors().size();
        }
    }

    /** A process that died mid-send leaves SENDING behind; the next attempt must first look for the message. */
    public long recoverExpiredLeases(Instant now) {
        return deliveries.updateMany(and(eq("state", "SENDING"), lte("leaseUntil", Date.from(now))),
                combine(set("state", "BLOCKED"), set("blockedReason", "UNCERTAIN"), set("blockedAt", Date.from(now)),
                        inc("deliveryRevision", 1L), set("verifyFirst", true), set("nextAttemptAt", Date.from(now)),
                        unset("leaseToken"), unset("leaseUntil"))).getModifiedCount();
    }

    /** The next due first post of a fresh approval (or its recovery); catch-up rows wait for {@link #claimCatchUp}. */
    public Optional<Claimed> claim(Instant now, Duration lease) { return claim(now, lease, ne("catchUp", true)); }

    /** The next due catch-up row; the sender only asks once no fresh first post is due. */
    public Optional<Claimed> claimCatchUp(Instant now, Duration lease) { return claim(now, lease, eq("catchUp", true)); }

    private Optional<Claimed> claim(Instant now, Duration lease, Bson priority) {
        String token = UUID.randomUUID().toString();
        var doc = deliveries.findOneAndUpdate(and(in("state", "PENDING", "BLOCKED"), lte("nextAttemptAt", Date.from(now)), priority),
                combine(set("state", "SENDING"), set("leaseToken", token), set("leaseUntil", Date.from(now.plus(lease))),
                        inc("attempts", 1), set("lastAttemptAt", Date.from(now))),
                new FindOneAndUpdateOptions().sort(Sorts.ascending("nextAttemptAt")).returnDocument(ReturnDocument.AFTER));
        if (doc == null) return Optional.empty();
        return Optional.of(new Claimed(doc.getString("_id"), doc.getString("offerId"), doc.getString("guildId"),
                doc.getString("channelId"), Optional.ofNullable(doc.getString("roleId")), doc.getInteger("attempts"),
                doc.getBoolean("verifyFirst", false), token, doc.getBoolean("catchUp", false),
                Optional.ofNullable(doc.getString("dropKey")).or(() -> Optional.ofNullable(doc.getString("announcementKey")))));
    }

    private boolean finish(Claimed c, Instant now, Bson... changes) {
        var all = new ArrayList<>(List.of(changes));
        all.add(unset("leaseToken")); all.add(unset("leaseUntil"));
        all.add(inc("deliveryRevision", 1L));
        return deliveries.updateOne(FreebieDeliveryStore.owned(c, now), combine(all))
                .getModifiedCount() == 1;
    }

    public boolean markSent(Claimed c, String messageId, Instant now) {
        return finish(c, now, set("state", "SENT"), set("messageId", messageId), set("finishedAt", Date.from(now)), unset("failure"), unset("blockedReason"), set("verifyFirst", false));
    }

    public boolean markRetry(Claimed c, FreebieFailure failure, String detail, Instant next, boolean verifyFirst, Instant now) {
        return finish(c, now, set("state", "PENDING"), set("nextAttemptAt", Date.from(next)), set("verifyFirst", verifyFirst),
                set("failure", failure.name()), set("failureDetail", truncate(detail)));
    }

    public boolean markFailed(Claimed c, FreebieFailure failure, String detail, Instant now) {
        return finish(c, now, set("state", "FAILED"), set("failure", failure.name()), set("failureDetail", truncate(detail)),
                set("finishedAt", Date.from(now)), set("verifyFirst", c.verifyFirst()), set("noticePending", failure.notifyServer()));
    }

    public boolean markCancelled(Claimed c, String reason, Instant now) {
        return finish(c, now, set("state", "CANCELLED"), set("failureDetail", reason), set("finishedAt", Date.from(now)));
    }

    /** Release without using up an attempt (e.g. Discord gateway temporarily disconnected). */
    public void release(Claimed c, Instant next, Instant now) {
        finish(c, now, set("state", "PENDING"), set("nextAttemptAt", Date.from(next)), inc("attempts", -1));
    }

    public long cancelPending(String offerId, String reason, Instant now) {
        return deliveries.updateMany(and(eq("offerId", offerId), in("state", "PENDING", "BLOCKED")),
                combine(set("state", "CANCELLED"), set("failureDetail", reason), set("finishedAt", Date.from(now)))).getModifiedCount();
    }

    public Counts counts(String offerId) {
        Map<String, Long> byState = new HashMap<>();
        for (Document d : deliveries.aggregate(List.of(Aggregates.match(eq("offerId", offerId)),
                Aggregates.group("$state", Accumulators.sum("n", 1L)))))
            byState.put(d.getString("_id"), ((Number) d.get("n")).longValue());
        return new Counts(byState.getOrDefault("SENT", 0L), byState.getOrDefault("FAILED", 0L),
                byState.getOrDefault("CANCELLED", 0L),
                byState.getOrDefault("PENDING", 0L) + byState.getOrDefault("SENDING", 0L) + byState.getOrDefault("BLOCKED", 0L));
    }

    public List<FailedDelivery> failures(String offerId, int limit) {
        return deliveries.find(and(eq("offerId", offerId), eq("state", "FAILED"))).sort(Sorts.ascending("_id")).limit(limit)
                .map(d -> new FailedDelivery(d.getString("guildId"), d.getString("channelId"),
                        FreebieFailure.valueOf(d.getString("failure")), d.getBoolean("serverNotified", false)))
                .into(new ArrayList<>());
    }

    private static String truncate(String text) {
        return text == null ? null : text.length() <= 300 ? text : text.substring(0, 300);
    }
}



