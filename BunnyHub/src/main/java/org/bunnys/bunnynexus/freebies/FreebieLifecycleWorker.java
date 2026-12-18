package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.freebies.FreebieLifecycle.Cancel;
import org.bunnys.bunnynexus.freebies.FreebieLifecycle.Kind;
import org.bunnys.bunnynexus.freebies.FreebieLifecycle.Skip;
import org.bunnys.bunnynexus.freebies.FreebieLifecycleStore.Job;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Runs ended-card edits and ending-soon reminders on the freebie sender thread, inside the alert sender's
 * in-flight budget. {@link FreebieSender} only calls {@link #tick} after it found no alert due, and this worker
 * never holds more than half the budget, so a new alert's first post always finds free slots. The global pause
 * applies because the sender returns before calling here. Database work and outcomes run on the sender thread,
 * never on JDA callback threads.
 */
final class FreebieLifecycleWorker {
    static final int MAX_IN_FLIGHT = FreebieSender.MAX_IN_FLIGHT / 2;
    private static final Duration LEASE = Duration.ofMinutes(3), TIMEOUT = Duration.ofSeconds(45);

    private final FreebieRepository repository;
    private final FreebieSubscriptions subscriptions;
    private final Executor executor;
    private final Clock clock;
    private int own; // Sender thread only.
    private volatile boolean closed;
    private FreebiePings budget;
    /** The per-channel ping budget for reminders that ping; without one they always do. */
    FreebieLifecycleWorker withPings(FreebiePings value) { budget = value; return this; }

    private FreebieDmGate gate = new FreebieDmGate();
    /** What may still change in people's DMs; edits of DMs hold a ticket of it. */
    FreebieLifecycleWorker withGate(FreebieDmGate value, java.util.function.BooleanSupplier dmsOn) { gate = value; dms = dmsOn; return this; }
    private java.util.function.BooleanSupplier dms = () -> true;

    FreebieLifecycleWorker(FreebieRepository repository, FreebieSubscriptions subscriptions, Executor executor, Clock clock) {
        this.repository = repository; this.subscriptions = subscriptions;
        this.executor = executor; this.clock = clock;
    }

    void close() { closed = true; }
    private FreebieLifecycleStore jobs() { return repository.lifecycle(); }
    int inFlight() { return own; }

    void tick(JDA client, AtomicInteger shared) { tick(client, shared, new AtomicInteger()); }

    /**
     * @param shared     the alert sender's in-flight counter; every slot taken here counts against it
     * @param background slots held by all lower-priority work (catch-up, DMs, this worker), capped together
     */
    /** Everything due, within the caps. The sender calls only {@link #claimOne}; housekeeping recovers leases. */
    void tick(JDA client, AtomicInteger shared, AtomicInteger background) {
        prepare();
        while (claimOne(client, shared, background)) { /* Until a cap is reached or nothing is due. */ }
    }

    /** Expired leases go back to the queue. Housekeeping does this for the running bot, not the sender tick. */
    void prepare() { if (!closed) jobs().recover(clock.instant()); }

    /**
     * Claims and starts at most one job when this worker, the background budget and the alert budget all have room.
     * @return true when a job was claimed (whatever its outcome), so the caller may offer the next slot
     */
    boolean claimOne(JDA client, AtomicInteger shared, AtomicInteger background) {
        if (closed || own >= MAX_IN_FLIGHT || shared.get() >= FreebieSender.MAX_IN_FLIGHT
                || background.get() >= FreebieSender.BACKGROUND_SLOTS) return false;
        var claimed = jobs().claim(clock.instant(), LEASE);
        if (claimed.isEmpty()) return false;
        own++; shared.incrementAndGet(); background.incrementAndGet();
        Runnable release = () -> { own--; shared.decrementAndGet(); background.decrementAndGet(); };
        boolean handedOff = false;
        try { handedOff = start(client, claimed.get(), release); }
        catch (RuntimeException failure) { log(failure); } // The lease expires and the job is recovered.
        finally { if (!handedOff) release.run(); }
        return true;
    }

    /** @return true when a Discord request is in flight and its completion will run {@code release} */
    private boolean start(JDA client, Job job, Runnable release) {
        Instant now = clock.instant();
        if (job.attempts() > FreebieLifecycle.MAX_ATTEMPTS) { jobs().failed(job, "attempts exhausted", now); return false; }
        if (job.recipientId() != null) return startPrivateEdit(client, job, release);
        if (job.kind() == Kind.REMIND) {
            var cancel = blocked(job, due(job, now), now);
            if (cancel.isPresent()) { jobs().cancelled(job, cancel.get(), now); return false; }
        }
        long guildId = Long.parseLong(job.guildId());
        if (client.isUnavailable(guildId)) { jobs().release(job, now.plus(Duration.ofMinutes(2)), now); return false; }
        Guild guild = client.getGuildById(guildId);
        if (guild == null) { jobs().skipped(job, Skip.BOT_REMOVED, now); return false; }
        var channel = guild.getChannelById(StandardGuildMessageChannel.class, job.channelId());
        if (channel == null) { jobs().skipped(job, Skip.UNKNOWN_CHANNEL, now); return false; }
        var self = guild.getSelfMember();
        String selfId = client.getSelfUser().getId();
        CompletableFuture<String> work;
        if (job.kind() == Kind.EDIT) {
            // Reading the card back needs history; editing its own message needs no send permission.
            if (!self.hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY)) {
                jobs().skipped(job, Skip.MISSING_ACCESS, now); return false;
            }
            String reference = FreebieMessages.reference(job.deliveryId());
            try {
                work = channel.retrieveMessageById(job.messageId()).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit()
                        .thenComposeAsync(message -> edit(job, message, selfId, reference, null), executor);
            } catch (RuntimeException failure) { work = CompletableFuture.failedFuture(failure); }
        } else {
            if (!self.hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS)) {
                jobs().skipped(job, Skip.MISSING_ACCESS, now); return false;
            }
            if (job.verifyFirst() && !self.hasPermission(channel, Permission.MESSAGE_HISTORY)) {
                jobs().skipped(job, Skip.HISTORY_UNAVAILABLE, now); return false;
            }
            CompletableFuture<Optional<Message>> existing;
            try {
                existing = job.verifyFirst()
                        ? channel.getHistory().retrievePast(50).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit()
                            .thenApply(messages -> messages.stream().filter(m -> m.getAuthor().getId().equals(selfId))
                                    .filter(m -> FreebieLifecycleMessages.carriesReminderReference(m, referenceKey(job))).findFirst())
                        : CompletableFuture.completedFuture(Optional.empty());
            } catch (RuntimeException failure) { existing = CompletableFuture.failedFuture(failure); }
            work = existing.thenComposeAsync(found -> found.isPresent()
                    ? CompletableFuture.completedFuture(found.get().getId()) : remind(job, guild, channel), executor);
        }
        complete(work, job, release);
        return true;
    }

    private boolean startPrivateEdit(JDA client, Job job, Runnable release) {
        if (job.kind() != Kind.EDIT) {
            jobs().skipped(job, Skip.NOT_OURS, clock.instant());
            return false;
        }
        // Nothing of ours changes in the DMs of someone who turned them off. Ticket first, then the subscription.
        var ticket = gate.edit(job.recipientId());
        Runnable over = () -> { ticket.close(); release.run(); };
        if (!dms.getAsBoolean() || repository.dmSubscribers().sections(job.recipientId()).isEmpty()) {
            ticket.close();
            jobs().skipped(job, Skip.UNSUBSCRIBED, clock.instant());
            return false;
        }
        CompletableFuture<String> work;
        try {
            String selfId = client.getSelfUser().getId();
            String reference = FreebieMessages.reference(job.deliveryId());
            work = client.openPrivateChannelById(job.recipientId()).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit()
                    .thenComposeAsync(channel -> {
                        if (!channel.getId().equals(job.channelId()))
                            return CompletableFuture.failedFuture(new Skipped(Skip.UNKNOWN_CHANNEL));
                        return channel.retrieveMessageById(job.messageId()).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit()
                                .thenComposeAsync(message -> edit(job, message, selfId, reference,
                                        () -> ticket.pass(() -> !closed && dms.getAsBoolean() && !repository.sendingPausedCached())), executor);
                    }, executor)
                    .exceptionallyCompose(error -> CompletableFuture.failedFuture(
                            ticket.ended() && cause(error) instanceof CancellationException ? new Skipped(Skip.UNSUBSCRIBED) : error));
        } catch (RuntimeException failure) { work = CompletableFuture.failedFuture(failure); }
        complete(work, job, over);
        return true;
    }

    private void complete(CompletableFuture<String> work, Job job, Runnable release) {
        work.whenComplete((messageId, error) -> dispatch(() -> {
            try { outcome(job, messageId, error); }
            catch (RuntimeException storage) { log(storage); }
            finally { release.run(); }
        }, release));
    }

    /** @param check asked before every HTTP attempt; null for a channel's card */
    private CompletableFuture<String> edit(Job job, Message message, String selfId, String reference, java.util.function.BooleanSupplier check) {
        if (!message.getAuthor().getId().equals(selfId) || !FreebieMessages.carriesReference(message, reference))
            return CompletableFuture.failedFuture(new Skipped(Skip.NOT_OURS));
        if (FreebieLifecycleMessages.isEnded(message, reference)) return CompletableFuture.completedFuture(message.getId());
        if (closed || !jobs().owns(job, clock.instant())) return CompletableFuture.failedFuture(new LeaseLost());
        // A card (personal DMs) is rebuilt from the offer in its ended state; an embed alert is edited in place.
        var offer = message.isUsingComponentsV2() ? repository.offer(job.offerId()).orElse(null) : null;
        if (message.isUsingComponentsV2() && offer == null) return CompletableFuture.failedFuture(new Skipped(Skip.NOT_OURS));
        var action = message.editMessage(offer != null
                        ? FreebieLifecycleMessages.endedCard(offer, job.deliveryId(), message.getComponents(), job.withdrawn(), clock.instant())
                        : FreebieLifecycleMessages.ended(message.getEmbeds(), message.getComponents(), reference, job.withdrawn()));
        if (check != null) action = action.setCheck(check);
        return action.timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit().thenApply(Message::getId);
    }

    private CompletableFuture<String> remind(Job job, Guild guild, StandardGuildMessageChannel channel) {
        Instant now = clock.instant();
        // Re-check right before posting: games may have ended or the setting changed since the claim.
        var due = due(job, now);
        var cancel = blocked(job, due, now);
        if (cancel.isPresent()) return CompletableFuture.failedFuture(new Cancelled(cancel.get()));
        boolean claimed = job.bucket() == null ? jobs().submitting(job, now)
                : jobs().submitting(job, now, due.stream().map(d -> d.offer().id()).toList());
        if (closed || !claimed) return CompletableFuture.failedFuture(new LeaseLost());
        // A reminder that pings goes through the channel's ping budget too, keyed by the reminder.
        Set<String> roles = pings(job, guild, due);
        if (!roles.isEmpty() && budget != null) {
            var take = budget.take(job.guildId(), job.channelId(), referenceKey(job), now);
            if (!take.allowed()) {
                BunnyLog.info("[Freebies] No ping for reminder " + referenceKey(job) + ": " + FreebiePings.since(take, now) + ".");
                roles = Set.of();
            }
        }
        return channel.sendMessage(FreebieLifecycleMessages.reminder(due, referenceKey(job), roles, now))
                .setNonce(FreebieLifecycleMessages.reminderNonce(referenceKey(job)))
                .timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit().thenApply(Message::getId);
    }

    /** History reference of a reminder: the job ID for channel reminders, the per-offer key for older jobs. */
    static String referenceKey(Job job) {
        return job.bucket() != null ? job.id() : FreebieLifecycleStore.remindId(job.offerId(), job.channelId());
    }

    /**
     * Roles the reminder pings: only for games whose section turned the reminder ping on, that were not sent quietly,
     * and whose saved role still exists. Off by default, so a reminder normally pings no one.
     */
    private Set<String> pings(Job job, Guild guild, List<FreebieLifecycleMessages.Due> due) {
        Set<String> roles = new TreeSet<>();
        for (var d : due) {
            if (d.offer().dlc() || repository.quiet(d.offer().id())) continue;
            subscriptions.find(job.guildId(), job.channelId(), d.offer().store()).filter(FreebieSubscriptions.Subscription::reminderPing)
                    .flatMap(FreebieSubscriptions.Subscription::roleId).filter(id -> guild.getRoleById(id) != null).ifPresent(roles::add);
        }
        return roles;
    }

    /** The games the reminder lists right now. */
    private List<FreebieLifecycleMessages.Due> due(Job job, Instant now) {
        if (job.bucket() != null) return channelDue(job, now);
        Optional<String> alert = Optional.ofNullable(job.messageId())
                .map(id -> FreebieLifecycleMessages.alertUrl(job.guildId(), job.channelId(), id));
        FreebieOffer anchor = repository.offer(job.offerId()).orElse(null);
        List<FreebieOffer> offers = job.groupKey() != null ? groupDue(job, anchor, now)
                : FreebieLifecycle.live(anchor, now) ? List.of(anchor) : List.of();
        return offers.stream().map(o -> new FreebieLifecycleMessages.Due(o, alert)).toList();
    }

    /**
     * A channel reminder's games: every live game ending in the job's bucket whose alert was sent in this channel and
     * whose section here still asks for a reminder at the job's hours, each only once its own reminder is due.
     */
    private List<FreebieLifecycleMessages.Due> channelDue(Job job, Instant now) {
        List<FreebieLifecycleMessages.Due> due = new ArrayList<>();
        for (var offer : jobs().endingBetween(job.bucket(), job.bucket().plus(FreebieLifecycleStore.BUCKET), now, MAX_GAMES)) {
            // Never attach silent DLC to a full-game reminder that may mention a role.
            if (offer.dlc() != job.id().endsWith(FreebieLifecycleStore.DLC_SUFFIX)) continue;
            var setting = subscriptions.find(job.guildId(), job.channelId(), offer.store());
            if (setting.isEmpty() || setting.get().reminderHours() != job.hours()) continue;
            for (var delivery : jobs().sentIn(offer.id(), List.of(job.channelId()))) {
                Date posted = delivery.getDate("finishedAt");
                var verdict = FreebieLifecycle.reminder(offer, job.hours(), delivery.getString("state"), delivery.getString("messageId"),
                        posted == null ? null : posted.toInstant(), now);
                if (verdict != FreebieLifecycle.Reminder.DUE) continue;
                due.add(new FreebieLifecycleMessages.Due(offer,
                        Optional.of(FreebieLifecycleMessages.alertUrl(job.guildId(), job.channelId(), delivery.getString("messageId")))));
                break;
            }
        }
        return due;
    }

    /** At most this many games in one reminder (Discord's description limit keeps each line readable). */
    static final int MAX_GAMES = 25;

    /** Why the reminder must not post, if any. */
    private Optional<Cancel> blocked(Job job, List<FreebieLifecycleMessages.Due> due, Instant now) {
        if (job.bucket() == null) return due.isEmpty() ? Optional.of(Cancel.OFFER_ENDED) : reminderCancel(job, due.getFirst().offer(), now);
        if (!due.isEmpty()) return Optional.empty();
        var anchor = repository.offer(job.offerId()).orElse(null);
        if (!FreebieLifecycle.live(anchor, now)) return Optional.of(Cancel.OFFER_ENDED);
        return reminderCancel(job, anchor, now).or(() -> Optional.of(Cancel.OFFER_ENDED));
    }

    /**
     * The games of an older grouped reminder: every live member of the announcement's pages in this channel that ends
     * at the same moment as the job's offer.
     */
    private List<FreebieOffer> groupDue(Job job, FreebieOffer anchor, Instant now) {
        if (anchor == null || anchor.realEnd().isEmpty()) return List.of();
        Instant end = anchor.realEnd().get();
        List<FreebieOffer> due = new ArrayList<>();
        for (var page : repository.announcements().pages(job.groupKey(), job.channelId()))
            for (String id : page.getList("members", String.class, List.of()))
                repository.offer(id).filter(o -> FreebieLifecycle.live(o, now) && o.realEnd().equals(Optional.of(end))
                        && due.stream().noneMatch(d -> d.id().equals(o.id()))).ifPresent(due::add);
        return due;
    }

    /** Why a reminder must not post now, if any: offer no longer live, setting off, or too close to the end. */
    private Optional<Cancel> reminderCancel(Job job, FreebieOffer offer, Instant now) {
        if (!FreebieLifecycle.live(offer, now)) return Optional.of(Cancel.OFFER_ENDED);
        var setting = subscriptions.find(job.guildId(), job.channelId(), offer.store());
        if (setting.isEmpty() || !FreebieLifecycle.REMINDER_HOURS.contains(setting.get().reminderHours())) return Optional.of(Cancel.SETTING_OFF);
        if (Duration.between(now, offer.realEnd().orElseThrow()).compareTo(FreebieLifecycle.MIN_LEFT) < 0) return Optional.of(Cancel.TOO_LATE);
        return Optional.empty();
    }

    private static Throwable cause(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }

    private void outcome(Job job, String messageId, Throwable error) {
        Instant now = clock.instant();
        Throwable cause = cause(error);
        if (cause == null) { jobs().done(job, messageId, now); return; }
        if (cause instanceof LeaseLost) return;
        if (cause instanceof Skipped skipped) { jobs().skipped(job, skipped.reason, now); return; }
        if (cause instanceof Cancelled cancelled) { jobs().cancelled(job, cancelled.reason, now); return; }
        var verdict = FreebieLifecycle.classify(cause);
        String detail = detail(cause);
        switch (verdict.outcome()) {
            case SKIP -> jobs().skipped(job, verdict.skip(), now);
            case FAIL -> jobs().failed(job, detail, now);
            case RETRY -> {
                // A reminder that may have been submitted is uncertain: the next attempt checks history first.
                var delay = FreebieLifecycle.retryDelay(job.attempts());
                if (delay.isEmpty()) jobs().failed(job, detail, now);
                else jobs().retry(job, now.plus(delay.get()), job.verifyFirst() || job.kind() == Kind.REMIND, detail, now);
            }
        }
    }

    /** Stored detail; never lets a malformed throwable stop the outcome from being recorded. */
    private static String detail(Throwable cause) {
        try { return FailureDiagnostics.describe(cause); }
        catch (RuntimeException unreadable) { return cause.getClass().getSimpleName(); }
    }

    private void dispatch(Runnable action, Runnable release) {
        try { executor.execute(action); }
        catch (RejectedExecutionException rejected) { release.run(); } // Lease remains recoverable after shutdown.
    }

    private static void log(RuntimeException failure) {
        BunnyLog.error("[Freebies] Card update or reminder will recover | " + FailureDiagnostics.describe(failure));
    }

    /** Control-flow outcomes decided before or instead of a Discord request. */
    private static final class Skipped extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        final Skip reason;
        Skipped(Skip reason) { super(reason.name(), null, false, false); this.reason = reason; }
    }
    private static final class Cancelled extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        final Cancel reason;
        Cancelled(Cancel reason) { super(reason.name(), null, false, false); this.reason = reason; }
    }
    private static final class LeaseLost extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        LeaseLost() { super("lease lost", null, false, false); }
    }
}
