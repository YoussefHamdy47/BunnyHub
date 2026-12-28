package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.CountOptions;
import com.mongodb.client.model.Projections;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Optional EGData enrichment on the discovery thread. Attaches region evidence to the exact Epic offer (same
 * namespace and catalog offer ID, overlapping window) and records separately identified Android/iOS offers of the
 * same namespace and official title. Failures leave everything unknown; nothing here creates, approves, revives or
 * ends a giveaway.
 */
final class FreebieEnrichment {
    static final Duration EVERY = Duration.ofMinutes(30), MAX_BACKOFF = Duration.ofHours(4);
    private final MongoCollection<Document> offers;
    private final EgDataFeed feed;
    private final Clock clock;
    private ScheduledExecutorService executor;
    private int failures;
    private volatile Instant lastAttempt, lastOk;
    private volatile String problem = "not checked yet";

    FreebieEnrichment(MongoCollection<Document> offers, EgDataFeed feed, Clock clock) {
        this.offers = offers; this.feed = feed; this.clock = clock;
    }

    // Run on the same single-threaded queue as scheduled polls, respecting failure backoff.
    void refreshForNewEpicGame() {
        if (failures == 0) {
            try { attempt(); }
            catch (RuntimeException failure) {
                BunnyLog.warning("[Freebies] Epic release enrichment failed | " + failure.getClass().getSimpleName());
            }
        }
    }

    void start(ScheduledExecutorService discoveryThread, long initialDelaySeconds) {
        executor = discoveryThread;
        executor.schedule(this::run, initialDelaySeconds, TimeUnit.SECONDS);
    }

    String status() {
        return "Last EGData enrichment: " + (lastAttempt == null ? "not yet" : "<t:" + lastAttempt.getEpochSecond() + ":R>")
                + (problem.isEmpty() ? " ✅" : " ⚠️ " + problem)
                + (lastOk == null ? "" : " · last success <t:" + lastOk.getEpochSecond() + ":R>");
    }

    private void run() {
        Duration next;
        try { next = attempt(); }
        catch (Throwable failure) {
            failures++; problem = "error: " + failure.getClass().getSimpleName();
            BunnyLog.warning("[Freebies] EGData enrichment failed | " + FailureDiagnostics.describe(failure));
            next = backoff();
        }
        try { if (!executor.isShutdown()) executor.schedule(this::run, Math.max(60, next.toSeconds()), TimeUnit.SECONDS); }
        catch (RejectedExecutionException shuttingDown) { /* Shutdown raced the reschedule. */ }
    }

    Duration attempt() {
        lastAttempt = clock.instant();
        var result = feed.poll();
        if (result.state() == EgDataIntake.State.FAILED) {
            failures++; problem = result.problem();
            BunnyLog.warning("[Freebies] EGData v1 failed: " + problem);
            return backoff();
        }
        Instant now = clock.instant();
        int changes = apply(result.offers(), now);
        long restricted = result.offers().stream().filter(o -> o.liveAt(now) &&
                (!FreebieRegions.blocked(Optional.of(o.regions()), now).isEmpty()
                || !FreebieRegions.only(Optional.of(o.regions()), now).isEmpty())).count();
        String summary = "[Freebies] EGData v1 " + result.state() + " offers=" + result.offers().size()
                + " restrictedLive=" + restricted + " changes=" + changes + " " + result.problem();
        if (result.state() == EgDataIntake.State.PARTIAL || result.offers().isEmpty()) BunnyLog.warning(summary);
        else if (lastOk == null || failures > 0) BunnyLog.success(summary);
        else BunnyLog.info(summary);
        failures = 0; problem = result.problem(); lastOk = clock.instant();
        return EVERY;
    }

    private Duration backoff() {
        Duration wait = EVERY.multipliedBy(1L << Math.min(failures, 3));
        return wait.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : wait;
    }

    /** Applies live entries only; upcoming ones never become claims. Returns the number of offers updated. */
    int apply(List<EgDataIntake.Offer> list, Instant now) {
        int changed = 0;
        // Titles EGData lists more than once among live PC giveaways are ambiguous: never matched by title.
        Map<String, Long> titles = new HashMap<>();
        for (var offer : list)
            if (!offer.vault() && offer.liveAt(now) && offer.platform() == EgDataIntake.Platform.PC) titles.merge(FreebieIdentity.normalized(offer.title()), 1L, Long::sum);
        for (var offer : list) {
            if (!offer.liveAt(now)) continue;
            if (offer.vault()) {
                // A mystery promotion is never a checkout or title-match candidate.
                changed += regions(offer, now, false);
                continue;
            }
            if (offer.platform() == EgDataIntake.Platform.PC && titles.get(FreebieIdentity.normalized(offer.title())) == 1)
                changed += unmatched(offer, now);
            changed += offer.platform() == EgDataIntake.Platform.PC ? regions(offer, now, titles.get(FreebieIdentity.normalized(offer.title())) == 1) : variant(offer, now);
        }
        return changed;
    }

    /**
     * GamerPower reports of Epic giveaways that no Epic report joined (GamerPower's dates are often wrong): matched by
     * exact normalized title to a live EGData PC giveaway that started before they did end, never across editions.
     * Epic's end replaces the saved one (pending: the review is refreshed; posted: cards are edited), and the exact
     * catalog identity is recorded unless another offer already has it, so region evidence and checkout follow. One
     * conditional write per offer; nothing is created, approved or reopened.
     */
    private int unmatched(EgDataIntake.Offer offer, Instant now) {
        String title = FreebieIdentity.normalized(offer.title());
        boolean identityFree = offers.countDocuments(and(eq("epicOffer.namespace", offer.identity().namespace()),
                eq("epicOffer.offerId", offer.identity().offerId())), new CountOptions().limit(1)) == 0;
        int changed = 0;
        for (Document d : offers.find(and(eq("source", "gamerpower"), eq("store", FreebieStore.EPIC.id()), exists("epicOffer", false),
                in("state", "PENDING", "APPROVED", "COMPLETED"))).projection(Projections.include("_id", "state", "title", "endsAt",
                "endsAtEstimated", "startsAt", "discoveredAt")).limit(100)) {
            if (!FreebieIdentity.normalized(d.getString("title")).equals(title)) continue;
            if (FreebieIdentity.editionConflict(d.getString("title"), offer.title())) continue;
            // GamerPower reports may carry no start; when the bot found the game stands in for it.
            var start = FreebieIdentity.start(d).or(() -> Optional.ofNullable(d.getDate("discoveredAt")).map(Date::toInstant));
            if (start.isEmpty() || !start.get().isBefore(offer.endsAt())) continue;
            boolean pending = d.getString("state").equals("PENDING");
            List<Bson> changes = new ArrayList<>();
            Date saved = d.getDate("endsAt");
            if (saved == null || !saved.toInstant().equals(offer.endsAt()) || d.getBoolean("endsAtEstimated", false)) {
                changes.add(set("endsAt", Date.from(offer.endsAt()))); changes.add(set("endsAtEstimated", false));
            }
            if (identityFree) changes.add(set("epicOffer", new Document("namespace", offer.identity().namespace())
                    .append("offerId", offer.identity().offerId())));
            if (changes.isEmpty()) continue;
            changes.add(set("egdataMatch", new Document("title", offer.title()).append("observedAt", Date.from(now))));
            changes.add(inc(pending ? "revision" : "cardRevision", 1L));
            if (pending) changes.add(set("reviewRefresh", true));
            if (offers.updateOne(and(eq("_id", d.getString("_id")), eq("state", d.getString("state")), exists("epicOffer", false)),
                    combine(changes)).getModifiedCount() == 1) {
                changed++;
                BunnyLog.info("[Freebies] " + d.getString("_id") + " checked against Epic (EGData): end "
                        + offer.endsAt() + (identityFree ? ", catalog identity recorded" : ""));
                if (identityFree) break; // The identity now belongs to this offer.
            }
        }
        return changed;
    }

    private static boolean overlaps(Document d, EgDataIntake.Offer offer) {
        var start = FreebieIdentity.start(d);
        var end = FreebieIdentity.comparableEnd(d);
        return start.isPresent() && end.isPresent() && start.get().isBefore(offer.endsAt()) && offer.startsAt().isBefore(end.get());
    }

    // Vault IDs belong to the teaser. Only attach regional evidence, never checkout identity.
    static boolean matchesVault(Document d, EgDataIntake.Offer offer) {
        Document official = d.get("official", Document.class);
        return official != null && offer.platform() == EgDataIntake.Platform.PC && offer.slug().isPresent()
                && official.get("identity") instanceof String identity && identity.startsWith("epic:vault/")
                && EpicLinks.productPage(offer.slug().get()).toString().equals(official.getString("pageUrl"))
                && official.get("title") instanceof String title
                && FreebieIdentity.normalized(title).equals(FreebieIdentity.normalized(offer.title()))
                && Date.from(offer.startsAt()).equals(official.get("startsAt"))
                && Date.from(offer.endsAt()).equals(official.get("endsAt"));
    }

    private int regions(EgDataIntake.Offer offer, Instant now, boolean uniqueTitle) {
        int changed = 0;
        Bson match = and(eq("epicOffer.namespace", offer.identity().namespace()),
                eq("epicOffer.offerId", offer.identity().offerId()));
        if (offer.vault()) match = eq("official.identity", offer.vaultIdentity());
        else if (uniqueTitle && offer.slug().isPresent())
            match = or(match, and(exists("epicOffer", false),
                    eq("official.pageUrl", EpicLinks.productPage(offer.slug().get()).toString())));
        for (Document d : offers.find(and(match, in("state", "PENDING", "APPROVED", "COMPLETED"))).limit(10)) {
            if (offer.vault()) {
                if (!FreebieIdentity.normalized(d.get("official", Document.class).getString("title"))
                        .equals(FreebieIdentity.normalized(offer.title()))) continue;
                BunnyLog.success("[Freebies] Matched Epic vault " + offer.identity().offerId()
                        + " blocked=" + FreebieRegions.blocked(Optional.of(offer.regions()), now)
                        + " only=" + FreebieRegions.only(Optional.of(offer.regions()), now));
            } else if (!d.containsKey("epicOffer") && !matchesVault(d, offer)) continue;
            if (!overlaps(d, offer)) continue; // A repeat giveaway of the same catalog offer is another occurrence.
            Document saved = Optional.ofNullable(d.get("regions", Document.class)).map(r -> r.get("egdata", Document.class)).orElse(null);
            var before = FreebieRegions.Evidence.read(saved);
            var evidence = offer.regions();
            boolean restrictionsChanged = before.map(b -> !b.blacklist().equals(evidence.blacklist())
                    || !b.whitelist().equals(evidence.whitelist()) || b.malformed() != evidence.malformed()).orElse(true);
            List<Bson> changes = new ArrayList<>(List.of(set("regions.egdata", evidence.toDocument()
                    .append("startsAt", Date.from(offer.startsAt())).append("endsAt", Date.from(offer.endsAt())))));
            if (restrictionsChanged) changes.add(inc(d.getString("state").equals("PENDING") ? "revision" : "cardRevision", 1L));
            if (restrictionsChanged && d.getString("state").equals("PENDING")) changes.add(set("reviewRefresh", true));
            if (offers.updateOne(and(eq("_id", d.getString("_id")), eq("state", d.getString("state"))), combine(changes)).getModifiedCount() == 1
                    && restrictionsChanged) changed++;
        }
        return changed;
    }

    private int variant(EgDataIntake.Offer offer, Instant now) {
        if (offer.slug().isEmpty()) return 0; // Without an official page there is nothing to link.
        String key = offer.platform() == EgDataIntake.Platform.ANDROID ? "android" : "ios";
        int changed = 0;
        for (Document d : offers.find(and(eq("epicOffer.namespace", offer.identity().namespace()),
                in("state", "PENDING", "APPROVED", "COMPLETED"), exists("official"))).limit(10)) {
            String official = d.get("official", Document.class).getString("title");
            // Same namespace alone does not prove the same game: the official title must match exactly (normalized).
            if (!FreebieIdentity.normalized(official).equals(FreebieIdentity.normalized(offer.title())) || !overlaps(d, offer)) continue;
            Document saved = Optional.ofNullable(d.get("variants", Document.class)).map(v -> v.get(key, Document.class)).orElse(null);
            if (saved != null && !offer.identity().offerId().equals(saved.getString("offerId"))) continue; // Conflicting identity: keep the first.
            boolean pending = d.getString("state").equals("PENDING");
            boolean reviewed = saved != null ? saved.getBoolean("reviewed", false) || pending : pending;
            var variant = new Document("namespace", offer.identity().namespace()).append("offerId", offer.identity().offerId())
                    .append("slug", offer.slug().get()).append("startsAt", Date.from(offer.startsAt())).append("endsAt", Date.from(offer.endsAt()))
                    .append("regions", offer.regions().toDocument()).append("provider", "egdata").append("observedAt", Date.from(now))
                    .append("reviewed", reviewed);
            boolean fresh = saved == null || saved.getBoolean("reviewed", false) != reviewed;
            List<Bson> changes = new ArrayList<>(List.of(set("variants." + key, variant)));
            if (fresh && pending) { changes.add(inc("revision", 1L)); changes.add(set("reviewRefresh", true)); }
            if (offers.updateOne(and(eq("_id", d.getString("_id")), eq("state", d.getString("state"))), combine(changes)).getModifiedCount() == 1
                    && fresh) changed++;
        }
        return changed;
    }
}
