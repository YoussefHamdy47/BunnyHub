package org.bunnys.bunnynexus.nintendo;

import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static com.mongodb.client.model.Updates.*;

/**
 * Switch news from Nintendo Life tips: each new matching item goes to the owner's review channel with our proposed
 * title; once approved (or posted automatically, for a type the owner switched on) it goes to every channel with
 * Switch Online, trials &amp; demos ({@link FreebieStore#SWITCH_NEWS}) and, as a counted DM, to everyone following
 * Switch. The owner's word is final: nothing is posted without approval unless automatic posting is on for that type,
 * which is allowed only for types whose title is a fixed pattern ({@link SwitchNewsRules.Type#fixedPattern}).
 */
final class SwitchNews {
    /** Older items are not news any more. */
    static final Duration MAX_AGE = Duration.ofDays(3);
    /** An automatic post waits this long, so Undo can stop it before anything is sent. */
    static final Duration HOLD = Duration.ofMinutes(30);
    /** The auto-on rule: at least this many decisions, and this share approved with our text unchanged. */
    static final int AUTO_MIN_DECISIONS = 20;
    static final double AUTO_MIN_UNCHANGED = 0.95;
    /** Undos in {@link SwitchNewsStore#UNDO_WINDOW} that turn automatic posting off again. */
    static final int AUTO_MAX_UNDOS = 2;
    static final int TRIES = 3, REVIEWS_PER_RUN = 5;

    interface Feed {
        /** Empty when unchanged since the last committed read. */
        Optional<List<NintendoLifeFeed.Tip>> read() throws IOException;
        void commit();
        void rollback();
    }
    interface Review { boolean post(MessageCreateData card); }
    interface Discord {
        boolean ready();
        /** The message id, or a problem. */
        Result send(String guildId, String channelId, MessageCreateData message);
        void delete(String guildId, String channelId, String messageId);
    }
    record Result(Optional<String> messageId, Optional<String> problem) {
        static Result sent(String id) { return new Result(Optional.of(id), Optional.empty()); }
        static Result failed(String problem) { return new Result(Optional.empty(), Optional.of(problem)); }
    }
    interface Dms { void plan(SwitchNewsStore.Item item, Instant now); }
    interface Health {
        void success(Instant now);
        void failure(String problem, Instant now);
        Health NONE = new Health() {
            @Override public void success(Instant now) {}
            @Override public void failure(String problem, Instant now) {}
        };
    }

    private final Feed feed;
    private final SwitchNewsStore store;
    private final Review review;
    private final Discord discord;
    private final Dms dms;
    private final Function<FreebieStore, Iterable<Subscription>> audience;
    private final BooleanSupplier paused;
    private final Health health;

    SwitchNews(Feed feed, SwitchNewsStore store, Review review, Discord discord, Dms dms,
               Function<FreebieStore, Iterable<Subscription>> audience, BooleanSupplier paused, Health health) {
        this.feed = feed; this.store = store; this.review = review; this.discord = discord; this.dms = dms;
        this.audience = audience; this.paused = paused; this.health = health;
    }

    /** One check: new items to review (or posted automatically), expiry, then delivery. */
    void run(Instant now) {
        try { read(now); }
        catch (IOException | RuntimeException failure) {
            health.failure(FailureDiagnostics.describe(failure), now);
            BunnyLog.warning("[Switch news] Nintendo Life unreadable | " + FailureDiagnostics.describe(failure));
        }
        for (var gone : store.expire(now)) store.expired(gone.type());
        store.forget(now);
        deliver(now);
    }

    /**
     * Reads the feed and handles each new matching item. The headline goes only onto the owner's review card; what is
     * stored is the guid, the link, the type and our own fields. A read whose cards could not all be posted is rolled
     * back, so the next check reads the feed again rather than seeing "unchanged".
     */
    int read(Instant now) throws IOException {
        var tips = feed.read();
        health.success(now);
        if (tips.isEmpty()) return 0;
        int handled = 0;
        boolean complete = true;
        for (var tip : tips.get()) {
            if (!tip.published().isAfter(now.minus(MAX_AGE)) || tip.published().isAfter(now.plus(Duration.ofDays(1)))) continue;
            String id = SwitchNewsStore.id(tip.guid());
            if (store.find(id).isPresent()) continue;
            var match = SwitchNewsRules.match(tip.headline(), tip.description(), tip.link().getPath(), tip.published(), now);
            if (match.isEmpty() || !now.isBefore(match.get().expiresAt())) continue;
            if (handled >= REVIEWS_PER_RUN) { complete = false; break; }
            var m = match.get();
            var stats = store.stats(m.type());
            boolean auto = autoAllowed(m.type(), stats) && stats.autoOn() && m.complete();
            var item = new SwitchNewsStore.Item(id, tip.guid(), tip.link(), m.type(), m.games(), m.title(), m.label(), m.until(), tip.published(),
                    now, m.expiresAt(), auto ? SwitchNewsStore.State.APPROVED : SwitchNewsStore.State.REVIEW,
                    auto ? Optional.of(m.title()) : Optional.empty(), auto ? Optional.of(m.label()) : Optional.empty(),
                    auto ? Optional.of("auto") : Optional.empty(), false, auto, auto ? Optional.of(now.plus(HOLD)) : Optional.empty(), Map.of(), Map.of());
            // The card first: an item is only recorded once the owner can see it.
            if (!review.post((auto ? SwitchNewsCards.autoPosted(item) : SwitchNewsCards.review(item, tip.headline())).message())) {
                complete = false;
                break;
            }
            if (store.add(item)) {
                handled++;
                if (auto) store.approved(m.type(), true);
            }
        }
        if (complete) feed.commit(); else feed.rollback();
        if (handled > 0) BunnyLog.success("[Switch news] " + handled + " item(s) for the owner");
        return handled;
    }

    /** Sends each approved item to every channel that wants it and doesn't have it yet, and queues its DMs once. */
    void deliver(Instant now) {
        if (paused.getAsBoolean()) return;
        for (var item : store.inState(SwitchNewsStore.State.APPROVED)) {
            if (!item.live(now) || item.holdUntil().map(now::isBefore).orElse(false)) continue;
            dms.plan(item, now);
            if (!discord.ready()) continue;
            int sent = 0;
            for (Subscription s : audience.apply(FreebieStore.SWITCH_NEWS)) {
                if (item.delivered().containsKey(s.channelId()) || item.failures().getOrDefault(s.channelId(), 0) >= TRIES) continue;
                if (!store.claim(item.id(), s.channelId())) continue;
                var result = discord.send(s.guildId(), s.channelId(), SwitchNewsCards.post(item, s.roleId()).message());
                if (result.messageId().isPresent()) { store.sent(item.id(), s.channelId(), s.guildId() + "/" + result.messageId().get()); sent++; }
                else {
                    store.failed(item.id(), s.channelId());
                    BunnyLog.warning("[Switch news] Post to " + s.guildId() + " failed: " + result.problem().orElse("unknown"));
                }
            }
            if (sent > 0) BunnyLog.success("[Switch news] Delivered " + item.id() + " to " + sent + " channel(s)");
        }
    }

    // ---- the owner's decisions --------------------------------------------------------------------------------------

    record Outcome(boolean done, String text, Optional<SwitchNewsStore.Item> item) {
        static Outcome no(String text) { return new Outcome(false, text, Optional.empty()); }
    }

    /**
     * Approves with the owner's title, label and date (typed in the form). Our text may be confirmed as it is or
     * edited; blanks must be filled, and a type that needs a membership, is a trial or is a sale is never "free".
     */
    Outcome approve(String actorId, String id, String title, String label, String dateText, Instant now) {
        var item = store.find(id).orElse(null);
        if (item == null) return Outcome.no("That item is no longer known.");
        if (item.state() != SwitchNewsStore.State.REVIEW) return Outcome.no("This item was already " + item.state().name().toLowerCase(Locale.ROOT) + ".");
        Optional<LocalDate> until;
        try { until = dateText == null || dateText.isBlank() ? Optional.empty() : Optional.of(LocalDate.parse(dateText.strip())); }
        catch (RuntimeException bad) { return Outcome.no("Write the date as 2026-12-19."); }
        if (until.isPresent() && until.get().isBefore(LocalDate.ofInstant(now, ZoneOffset.UTC))) return Outcome.no("That date has already passed.");
        String t = title == null ? "" : title.strip().replaceAll("\\s+", " "), l = label == null ? "" : label.strip().replaceAll("\\s+", " ");
        var problem = SwitchNewsRules.problem(item.type(), t, l, until);
        if (problem.isPresent()) return Outcome.no(problem.get());
        boolean unchanged = t.equals(item.proposedTitle()) && l.equals(item.proposedLabel()) && until.equals(item.until());
        Instant expires = until.map(d -> d.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()).orElse(item.expiresAt());
        if (!expires.isAfter(now)) expires = now.plus(item.type().keep);
        var moved = store.move(id, SwitchNewsStore.State.REVIEW, SwitchNewsStore.State.APPROVED, set("title", t), set("label", l),
                until.map(d -> set("until", d.toString())).orElse(unset("until")), set("expiresAt", Date.from(expires)),
                set("decidedBy", actorId), set("decidedAt", Date.from(now)), set("changed", !unchanged));
        if (moved.isEmpty()) return Outcome.no("Someone else decided this item a moment ago.");
        store.approved(item.type(), unchanged);
        return new Outcome(true, "Approved", moved);
    }

    Outcome reject(String actorId, String id, Instant now) {
        var item = store.find(id).orElse(null);
        if (item == null) return Outcome.no("That item is no longer known.");
        var moved = store.move(id, SwitchNewsStore.State.REVIEW, SwitchNewsStore.State.REJECTED, set("decidedBy", actorId), set("decidedAt", Date.from(now)));
        if (moved.isEmpty()) return Outcome.no("This item was already decided.");
        store.rejected(item.type());
        return new Outcome(true, "Rejected", moved);
    }

    /**
     * Takes back an automatic post: nothing more is sent (its queued DMs are cancelled as the item is gone), and server
     * posts already sent are deleted. Two undos in 30 days turn automatic posting off for the type.
     */
    Outcome undo(String actorId, String id, Instant now) {
        var item = store.find(id).orElse(null);
        if (item == null) return Outcome.no("That item is no longer known.");
        if (!item.auto()) return Outcome.no("Only automatic posts can be undone.");
        var moved = store.move(id, SwitchNewsStore.State.APPROVED, SwitchNewsStore.State.UNDONE, set("decidedBy", actorId), set("decidedAt", Date.from(now)));
        if (moved.isEmpty()) return Outcome.no("This item was already undone or has ended.");
        int deleted = 0;
        for (var entry : moved.get().delivered().entrySet()) {
            String[] at = entry.getValue().split("/", 2);
            if (at.length == 2) { discord.delete(at[0], entry.getKey(), at[1]); deleted++; }
        }
        var stats = store.undone(item.type(), now);
        String text = "Undone" + (deleted > 0 ? ", " + deleted + " server post(s) deleted" : ", nothing had been sent");
        if (stats.autoOn() && stats.recentUndos(now) >= AUTO_MAX_UNDOS) {
            store.auto(item.type(), false);
            text += ". Automatic posting for " + item.type().name + " is now off (" + AUTO_MAX_UNDOS + " undos in 30 days)";
        }
        return new Outcome(true, text, moved);
    }

    /**
     * The auto-on rule: only a type whose title is a fixed pattern with names only (never trials or sales), after at
     * least {@link #AUTO_MIN_DECISIONS} decisions with {@link #AUTO_MIN_UNCHANGED} or more approved unchanged.
     */
    static boolean autoAllowed(SwitchNewsRules.Type type, SwitchNewsStore.Stats stats) {
        return type.fixedPattern && !type.reviewOnly() && stats.decisions() >= AUTO_MIN_DECISIONS && stats.unchangedRate() >= AUTO_MIN_UNCHANGED;
    }

    /** Why automatic posting can't be switched on for {@code type}, or empty when it can. */
    static Optional<String> autoRefusal(SwitchNewsRules.Type type, SwitchNewsStore.Stats stats) {
        if (!type.fixedPattern) return Optional.of(type.name + " always needs your review: its title has free text"
                + (type.needsDate || type == SwitchNewsRules.Type.SALE ? " and a date read from the article." : "."));
        if (stats.decisions() < AUTO_MIN_DECISIONS) return Optional.of("Needs " + AUTO_MIN_DECISIONS + " decisions first; " + stats.decisions() + " so far.");
        if (stats.unchangedRate() < AUTO_MIN_UNCHANGED) return Optional.of(String.format(Locale.ROOT,
                "Needs %d%% approved unchanged; %.0f%% so far.", Math.round(AUTO_MIN_UNCHANGED * 100), stats.unchangedRate() * 100));
        return Optional.empty();
    }

    String setAuto(SwitchNewsRules.Type type, boolean on) {
        var stats = store.stats(type);
        if (!on) { store.auto(type, false); return "Automatic posting for " + type.name + " is off."; }
        var refusal = autoRefusal(type, stats);
        if (refusal.isPresent()) return "Not switched on. " + refusal.get();
        store.auto(type, true);
        return "Automatic posting for " + type.name + " is on. Each post waits " + HOLD.toMinutes() + " minutes with an Undo button; "
                + AUTO_MAX_UNDOS + " undos in 30 days switch it off again.";
    }
}
