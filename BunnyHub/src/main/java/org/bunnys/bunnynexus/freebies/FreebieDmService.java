package org.bunnys.bunnynexus.freebies;

import org.bunnys.bunnynexus.freebies.FreebieDmDelivery.Consent;
import org.bunnys.bunnynexus.freebies.FreebieDmDelivery.Delivery;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Subscribe/unsubscribe for personal DM alerts, used by {@code /free-games dms}, the Unsubscribe button and the
 * website. Blocking database work; command workers only.
 */
public final class FreebieDmService {
    /**
     * {@code CONFLICT}: the DMs are no longer what the person was looking at; nothing changed. {@code DM_UNKNOWN}: no
     * clear answer about the consent DM, so DMs stay off and it may still have arrived.
     */
    public enum Subscribed { SUBSCRIBED, EDITED, FULL, DISABLED, BUSY, DM_CLOSED, NO_SHARED_SERVER, DM_UNKNOWN, CONFLICT }

    public enum State { OFF, PENDING, ON }

    /**
     * One person's DM alerts.
     *
     * @param version      changes with every change, and is never the same again
     * @param full         no free place right now; only advice, {@link #subscribe} decides
     * @param sentToday    counted against today's limit; empty when off or unreadable
     * @param pendingUntil when an unfinished setup is given up
     */
    public record Status(boolean enabled, State state, Set<FreebieSection> sections, String version, boolean full,
                         OptionalInt sentToday, Optional<Instant> pendingUntil, Set<FreebieDmNews.Extra> extras) {
        public Status(boolean enabled, State state, Set<FreebieSection> sections, String version, boolean full,
                      OptionalInt sentToday, Optional<Instant> pendingUntil) {
            this(enabled, state, sections, version, full, sentToday, pendingUntil, Set.of());
        }

        public Optional<Set<FreebieSection>> subscribed() { return state == State.ON ? Optional.of(sections) : Optional.empty(); }
    }

    /** @param stillSending messages that had already left for Discord and have no answer yet */
    public record Off(boolean was, int stillSending) {}

    /** How long Turn Off waits for a message that already left. DMs are off before it starts waiting. */
    static final Duration SETTLE = Duration.ofSeconds(4);
    private static final Duration LOOK_AGAIN = Duration.ofMillis(250);

    private final FreebieConfig config;
    private final FreebieRepository repository;
    private final FreebieDmGate gate;
    private final Clock clock;
    private final Runnable wake;
    private final Duration settle;
    private final java.util.function.BooleanSupplier on;

    FreebieDmService(FreebieConfig config, FreebieRepository repository, Clock clock) {
        this(config, repository, new FreebieDmGate(), clock, () -> {}, Duration.ZERO);
    }

    /** {@code wake}: wakes the sender ({@link FreebieSender#wake}) once a subscription is saved. */
    FreebieDmService(FreebieConfig config, FreebieRepository repository, FreebieDmGate gate, Clock clock, Runnable wake, Duration settle) {
        this(config, repository, gate, clock, wake, settle, config::dmEnabled);
    }

    /** {@code on}: DMs aren't off for everyone; asked before every attempt to send. */
    FreebieDmService(FreebieConfig config, FreebieRepository repository, FreebieDmGate gate, Clock clock, Runnable wake, Duration settle,
                     java.util.function.BooleanSupplier on) {
        this.config = config; this.repository = repository; this.gate = gate; this.clock = clock; this.wake = wake; this.settle = settle; this.on = on;
    }

    private FreebieDmSubscribers rows() { return repository.dmSubscribers(); }

    public boolean enabled() { return on.getAsBoolean(); }

    public Optional<Set<FreebieSection>> current(String userId) { return rows().sections(userId); }

    public Status status(String userId) {
        Instant now = clock.instant();
        var row = rows().find(userId, now);
        boolean full = row.isEmpty() && enabled() && rows().full(config.dmMaxSubscribers());
        if (row.isEmpty()) return new Status(enabled(), State.OFF, Set.of(), gate.offVersion(userId), full, OptionalInt.empty(), Optional.empty());
        var r = row.get();
        return r.active() ? new Status(enabled(), State.ON, r.sections(), r.version(), false, r.sentToday(now), Optional.empty(), r.extras())
                : new Status(enabled(), State.PENDING, r.sections(), r.version(), false, OptionalInt.empty(), Optional.of(r.pendingUntil()), r.extras());
    }

    /** What the person is looking at, for a control that acts on it later. */
    public String version(String userId) {
        return rows().find(userId, clock.instant()).map(FreebieDmSubscribers.Row::version).orElseGet(() -> gate.offVersion(userId));
    }

    /**
     * Edits the subscription {@code version} stands for, or (off) holds a slot, sends the consent DM and only then saves
     * the subscription. A DM that did not arrive frees the slot again. Nothing changes when the DMs are no longer what
     * {@code version} says: not before it starts, and not while the consent DM is on its way.
     */
    public Subscribed subscribe(String userId, String version, Set<FreebieSection> sections, Consent consent) {
        return subscribe(userId, version, sections, null, consent);
    }

    /**
     * As above, also setting the extra alerts; {@code extras} null keeps the ones there (none for someone new). At least
     * one section or extra alert.
     */
    public Subscribed subscribe(String userId, String version, Set<FreebieSection> sections, Set<FreebieDmNews.Extra> extras, Consent consent) {
        if (sections.isEmpty() && (extras == null || extras.isEmpty())) throw new IllegalArgumentException("Pick at least one section.");
        if (!enabled()) return Subscribed.DISABLED;
        Instant now = clock.instant();
        var row = rows().find(userId, now);
        if (!row.map(FreebieDmSubscribers.Row::version).orElseGet(() -> gate.offVersion(userId)).equals(version)) return Subscribed.CONFLICT;
        if (row.isPresent()) {
            if (!row.get().active()) return Subscribed.BUSY;
            if (!rows().edit(row.get(), sections, extras, now)) return Subscribed.CONFLICT;
            gate.follows(userId, sections);
            repository.dmJobs().recheckForUser(userId, now);
            return Subscribed.EDITED;
        }
        var held = rows().reserve(userId, sections, extras == null ? Set.of() : extras, config.dmMaxSubscribers(), now);
        switch (held.result()) {
            case FULL: return Subscribed.FULL;
            case DISABLED: return Subscribed.DISABLED;
            case BUSY: return Subscribed.BUSY;
            default: break;
        }
        String sub = held.sub();
        Delivery delivery;
        try (var ticket = gate.consent(userId, this::enabled)) {
            // The ticket is open and the slot is held: a Turn Off from here on ends both. One just before is seen here.
            delivery = gate.offVersion(userId).equals(version) ? consent.send(FreebieDm.consent(sections, extras == null ? Set.of() : extras), ticket) : Delivery.STOPPED;
        } catch (RuntimeException failure) { rows().release(userId, sub); throw failure; }
        if (delivery != Delivery.SENT) {
            rows().release(userId, sub);
            return switch (delivery) {
                case CLOSED -> Subscribed.DM_CLOSED;
                case NO_SHARED_SERVER -> Subscribed.NO_SHARED_SERVER;
                case STOPPED -> Subscribed.CONFLICT;
                case DISABLED -> Subscribed.DISABLED;
                default -> Subscribed.DM_UNKNOWN;
            };
        }
        if (!enabled()) { rows().release(userId, sub); return Subscribed.DISABLED; } // Off for everyone while it was on its way.
        // Turned off meanwhile, or a slow consent DM outlived the hold; either way nothing is on.
        if (!rows().activate(userId, sub, clock.instant())) return Subscribed.CONFLICT;
        gate.turnedOn(userId);
        wake.run(); // Only schedules a tick; anything queued for the new subscriber goes out without an idle wait.
        return Subscribed.SUBSCRIBED;
    }

    /**
     * Turns off only {@code userId}'s own DMs: a subscription or an unfinished setup. Saved first; then every DM still
     * being prepared, queued or retried ends, and what already left for Discord is waited for a short time. Safe to
     * repeat, from any thread, beside anything else of theirs.
     */
    public Off turnOff(String userId) {
        gate.turningOff(userId);
        boolean removed = rows().unsubscribe(userId);
        var leaving = gate.turnedOff(userId);
        long deadline = System.nanoTime() + settle.toNanos();
        try {
            repository.dmJobs().stopForUser(userId, clock.instant());
            int here = FreebieDmGate.settle(leaving, settle);
            // Sent by another bot process (a deploy), or its answer is still being recorded by this one.
            long open = repository.dmJobs().leaving(userId, clock.instant());
            while (open > 0 && deadline - System.nanoTime() > 0) {
                Thread.sleep(Math.max(1, Math.min(LOOK_AGAIN.toMillis(), (deadline - System.nanoTime()) / 1_000_000)));
                open = repository.dmJobs().leaving(userId, clock.instant());
            }
            return new Off(removed, (int) Math.max(here, open));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Off(removed, Math.max(1, leaving.size()));
        } catch (com.mongodb.MongoException unknown) {
            // DMs are off; only whether one had already left could not be read.
            BunnyLog.warning("[Freebies] DMs are off; queued ones end when they are next looked at | " + FailureDiagnostics.describe(unknown));
            return new Off(removed, Math.max(1, leaving.size()));
        }
    }
}
