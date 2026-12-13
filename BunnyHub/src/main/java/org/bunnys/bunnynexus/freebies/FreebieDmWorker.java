package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import org.bunnys.bunnynexus.freebies.FreebieDmJobs.Job;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Sends personal game DMs on the freebie sender thread, inside the alert sender's budget: {@link FreebieSender}
 * calls {@link #tick} only once no channel alert is due, and all lower-priority work together holds at most
 * {@link FreebieSender#BACKGROUND_SLOTS}. The global pause applies because the sender returns before calling here.
 * Database work and outcomes run on the sender thread, never on JDA callback threads.
 */
final class FreebieDmWorker {
    static final int MAX_IN_FLIGHT = FreebieSender.MAX_IN_FLIGHT / 2;
    private static final Duration LEASE = Duration.ofMinutes(3), PAUSED_FOR = Duration.ofMinutes(2);
    static final Duration TIMEOUT = Duration.ofSeconds(45);

    private final FreebieRepository repository;
    private final Executor executor;
    private final Clock clock;
    private int own; // Sender thread only.
    private volatile boolean closed;

    private final FreebieDmGate gate;
    private final BooleanSupplier enabled;

    /** @param enabled personal DMs run at all (the owner's switch) */
    FreebieDmWorker(FreebieRepository repository, FreebieDmGate gate, BooleanSupplier enabled, Executor executor, Clock clock) {
        this.repository = repository; this.gate = gate; this.enabled = enabled; this.executor = executor; this.clock = clock;
    }

    /** From memory, so it costs nothing to ask before every attempt. */
    private boolean allowed() { return !closed && enabled.getAsBoolean() && !repository.sendingPausedCached(); }

    void close() { closed = true; }
    int inFlight() { return own; }
    private FreebieDmJobs jobs() { return repository.dmJobs(); }
    private FreebieDmSubscribers subscribers() { return repository.dmSubscribers(); }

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
        if (job.attempts() > FreebieFailure.MAX_ATTEMPTS) { jobs().failed(job, "attempts exhausted", now); return false; }
        if (!enabled.getAsBoolean()) { jobs().cancelled(job, FreebieDm.Cancel.OFF, now); return false; }
        if (FreebieDmNews.isNews(job.offerId())) return startNews(client, job, release, now);
        var offer = repository.offer(job.offerId()).orElse(null);
        if (!FreebieDm.live(offer, now)) { jobs().cancelled(job, FreebieDm.Cancel.OFFER_ENDED, now); return false; }
        // The ticket first, then the subscription: a Turn Off either ends the ticket or is seen here.
        var ticket = gate.game(job.userId(), offer.store().section());
        boolean handedOff = false;
        try {
            if (unsubscribed(job, offer)) { jobs().cancelled(job, FreebieDm.Cancel.UNSUBSCRIBED, now); return false; }
            return handedOff = send(client, job, ticket, release, now, true, () -> unsubscribed(job, offer), at -> {
                // Re-check right before posting: the offer may have been stopped or the user unsubscribed meanwhile.
                var fresh = repository.offer(job.offerId()).orElse(null);
                if (!FreebieDm.live(fresh, at)) throw new Cancelled(FreebieDm.Cancel.OFFER_ENDED);
                if (ticket.ended() || unsubscribed(job, fresh)) throw new Cancelled(FreebieDm.Cancel.UNSUBSCRIBED);
                return FreebieDm.card(fresh, job.id());
            });
        } finally { if (!handedOff) ticket.close(); }
    }

    /**
     * Console news (an extra alert, or Switch news the owner approved): the same steps as a game, except that extras
     * never count toward the daily limit, and the content comes from where the news system keeps it.
     */
    private boolean startNews(JDA client, Job job, Runnable release, Instant now) {
        var news = repository.dmNews().find(job.offerId()).filter(n -> n.live(now)).orElse(null);
        if (news == null) { jobs().cancelled(job, FreebieDm.Cancel.OFFER_ENDED, now); return false; }
        var ticket = gate.game(job.userId(), news.section());
        boolean handedOff = false;
        try {
            if (unsubscribed(job, news)) { jobs().cancelled(job, FreebieDm.Cancel.UNSUBSCRIBED, now); return false; }
            return handedOff = send(client, job, ticket, release, now, news.counted(), () -> unsubscribed(job, news), at -> {
                var fresh = repository.dmNews().find(job.offerId()).filter(n -> n.live(at)).orElse(null);
                if (fresh == null) throw new Cancelled(FreebieDm.Cancel.OFFER_ENDED);
                if (ticket.ended() || unsubscribed(job, fresh)) throw new Cancelled(FreebieDm.Cancel.UNSUBSCRIBED);
                return FreebieDm.newsCard(FreebieDmNews.card(fresh).orElseThrow(() -> new Cancelled(FreebieDm.Cancel.OFFER_ENDED)), job.id());
            });
        } finally { if (!handedOff) ticket.close(); }
    }

    /**
     * Counts the DM when it {@code counts} (once, before the first submission; a recovered or retried DM is never
     * counted again), then opens the DM channel and sends what {@code message} builds at that moment.
     */
    private boolean send(JDA client, Job job, FreebieDmGate.Ticket ticket, Runnable release, Instant now, boolean counts,
                         java.util.function.BooleanSupplier unsubscribed, java.util.function.Function<Instant, MessageCreateData> message) {
        if (counts && !job.counted()) {
            if (!subscribers().countToday(job.userId(), now)) {
                // Not counted: either today's limit, or DMs were turned off a moment ago.
                if (unsubscribed.getAsBoolean()) jobs().cancelled(job, FreebieDm.Cancel.UNSUBSCRIBED, now);
                else jobs().skipped(job, FreebieDm.Skip.DAILY_CAP, now);
                return false;
            }
            if (!jobs().counted(job, now)) return false; // Lease lost; recovery takes it from here.
        }
        CompletableFuture<String> work;
        try {
            work = client.openPrivateChannelById(job.userId()).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit()
                    .thenComposeAsync(channel -> deliver(client, job, ticket, channel, message), executor);
        } catch (RuntimeException failure) { work = CompletableFuture.failedFuture(failure); }
        // The ticket is over once the outcome is recorded, so a Turn Off waiting for it never finds a half-finished row.
        Runnable over = () -> { ticket.close(); release.run(); };
        work.whenComplete((messageId, error) -> dispatch(() -> {
            try { outcome(job, ticket, messageId, error); }
            catch (RuntimeException storage) { log(storage); }
            finally { over.run(); }
        }, over));
        return true;
    }

    private CompletableFuture<String> deliver(JDA client, Job job, FreebieDmGate.Ticket ticket, PrivateChannel channel,
                                              java.util.function.Function<Instant, MessageCreateData> message) {
        CompletableFuture<Optional<Message>> existing = job.verifyFirst()
                ? channel.getHistory().retrievePast(50).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit()
                    .thenApply(messages -> messages.stream().filter(m -> m.getAuthor().getId().equals(client.getSelfUser().getId()))
                            .filter(m -> FreebieDm.carriesReference(m, job.id())).findFirst())
                : CompletableFuture.completedFuture(Optional.empty());
        return existing.thenComposeAsync(found -> {
            if (found.isPresent()) return CompletableFuture.completedFuture(found.get().getId());
            Instant now = clock.instant();
            MessageCreateData data;
            try { data = message.apply(now); }
            catch (Cancelled cancelled) { return CompletableFuture.failedFuture(cancelled); }
            if (!allowed()) return CompletableFuture.failedFuture(new Held());
            if (!jobs().submitting(job, channel.getId(), now)) return CompletableFuture.failedFuture(new LeaseLost());
            // Asked before every HTTP attempt, also the retries and after rate-limit waits.
            return channel.sendMessage(data).setNonce(FreebieDm.nonce(job.id()))
                    .setCheck(() -> ticket.pass(this::allowed)).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).submit().thenApply(Message::getId);
        }, executor);
    }

    /** No longer the subscription this DM was planned for, or not this section any more. */
    private boolean unsubscribed(Job job, FreebieOffer offer) {
        return subscribers().planned(job).filter(row -> row.sections().contains(offer.store().section())).isEmpty();
    }

    /** No longer the subscription this news DM was planned for, or it no longer has that extra alert or section. */
    private boolean unsubscribed(Job job, FreebieDmNews.News news) {
        return subscribers().planned(job).filter(row -> news.extra().map(row.extras()::contains)
                .orElseGet(() -> row.sections().contains(news.section()))).isEmpty();
    }

    private void outcome(Job job, FreebieDmGate.Ticket ticket, String messageId, Throwable error) {
        Instant now = clock.instant();
        if (error != null && !FreebieDmDelivery.answered(error)) ticket.unanswered();
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause == null) { jobs().sent(job, messageId, now); return; }
        if (cause instanceof LeaseLost) return;
        if (cause instanceof Cancelled cancelled) { jobs().cancelled(job, cancelled.reason, now); return; }
        if (cause instanceof Held) { jobs().held(job, now.plus(PAUSED_FOR), now); return; }
        // The check said no before an attempt. The next claim looks at why; an earlier attempt may have arrived, so it
        // reads the history first.
        if (cause instanceof CancellationException) {
            if (ticket.ended()) jobs().cancelled(job, FreebieDm.Cancel.UNSUBSCRIBED, now);
            else jobs().held(job, now.plus(PAUSED_FOR), now);
            return;
        }
        String detail = detail(cause);
        switch (FreebieDm.classify(cause)) {
            case UNREACHABLE -> {
                // Discord will never deliver to this user: drop their subscription and everything queued for them.
                if (jobs().cancelled(job, FreebieDm.Cancel.CANNOT_DM, now)) {
                    // Not a subscription the person made since.
                    var row = subscribers().planned(job);
                    if (row.isEmpty()) return;
                    gate.turningOff(job.userId());
                    if (!subscribers().drop(row.get())) return;
                    gate.turnedOff(job.userId());
                    jobs().cancelForUser(job.userId(), FreebieDm.Cancel.CANNOT_DM, now);
                }
            }
            case FAIL -> jobs().failed(job, detail, now);
            case RETRY -> {
                Duration delay = FreebieFailure.backoff(job.attempts());
                if (delay == null) jobs().failed(job, detail, now);
                else jobs().retry(job, now.plus(delay), true, detail, now);
            }
        }
    }

    private static String detail(Throwable cause) {
        try { return FailureDiagnostics.describe(cause); }
        catch (RuntimeException unreadable) { return cause.getClass().getSimpleName(); }
    }

    private void dispatch(Runnable action, Runnable release) {
        try { executor.execute(action); }
        catch (RejectedExecutionException rejected) { release.run(); } // Lease remains recoverable after shutdown.
    }

    private static void log(RuntimeException failure) {
        BunnyLog.error("[Freebies] Game DM will recover | " + FailureDiagnostics.describe(failure));
    }

    private static final class Cancelled extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        final FreebieDm.Cancel reason;
        Cancelled(FreebieDm.Cancel reason) { super(reason.name(), null, false, false); this.reason = reason; }
    }
    private static final class Held extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        Held() { super("held", null, false, false); }
    }
    private static final class LeaseLost extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        LeaseLost() { super("lease lost", null, false, false); }
    }
}
