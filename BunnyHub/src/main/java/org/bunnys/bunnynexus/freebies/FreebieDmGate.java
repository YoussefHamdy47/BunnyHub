package org.bunnys.bunnynexus.freebies;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * What may still leave this process for a person's DMs. Everything sent there holds a {@link Ticket}; JDA asks it
 * right before every HTTP attempt ({@code RestAction.setCheck}): the first one, every retry, and after every
 * rate-limit wait. {@link #turnedOff} ends every ticket of a person, so nothing that had not left by then ever does.
 *
 * <p>Order that makes it safe without a database read per attempt: a sender takes its ticket and then reads the
 * subscription; Turn Off deletes the subscription and then ends the tickets. Whichever came first, the other sees it.
 *
 * <p>Memory only, for this process. Another bot process (a deploy) is covered by the durable jobs: Turn Off takes away
 * the lease of every DM that was not submitted yet ({@link FreebieDmJobs#stopForUser}), and counts those that were.
 */
public final class FreebieDmGate {
    /** The one everything in the running bot shares. */
    public static final FreebieDmGate PROCESS = new FreebieDmGate();

    public enum Kind { GAME, CONSENT, TEST, EDIT }

    /** Permission to send one message. */
    public static final class Ticket implements AutoCloseable {
        private final FreebieDmGate gate;
        private final String userId;
        private final Kind kind;
        private final FreebieSection section;
        private final BooleanSupplier on;
        private boolean valid = true, left, closed, unanswered, disabled;

        private Ticket(FreebieDmGate gate, String userId, Kind kind, FreebieSection section, BooleanSupplier on) {
            this.gate = gate; this.userId = userId; this.kind = kind; this.section = section; this.on = on;
        }

        /** {@link #pass(BooleanSupplier)} for a consent or test DM: while DMs aren't off for everyone. */
        public synchronized boolean pass() {
            if (pass(on)) return true;
            disabled = valid && !closed;
            return false;
        }

        /** Stopped because DMs are off for everyone. */
        public synchronized boolean disabled() { return disabled; }

        /** An attempt was let through. Whether Discord refused it (a rate limit) or took it isn't known here. */
        public synchronized boolean left() { return left; }

        /** Asked right before each HTTP attempt. Once it answered true, the message may be on its way. */
        public synchronized boolean pass(BooleanSupplier allowed) {
            if (!valid || closed || !allowed.getAsBoolean()) return false;
            left = true;
            return true;
        }

        /** Ended before it was done: Turn Off, deletion, or a section that is no longer followed. */
        public synchronized boolean ended() { return !valid; }

        /** True when the message may be on its way. */
        private synchronized boolean end() { valid = false; return left && !closed; }

        /** Discord gave no clear answer to what left, so it may still arrive. */
        public synchronized void unanswered() { unanswered = left; }

        /** The request is over, whatever came of it. */
        @Override public void close() {
            synchronized (this) {
                if (closed) return;
                closed = true;
                notifyAll();
            }
            gate.remove(this);
        }

        /** True once Discord answered. */
        private synchronized boolean awaitAnswer(long nanos) {
            long deadline = System.nanoTime() + nanos;
            while (!closed) {
                long left = deadline - System.nanoTime();
                if (left <= 0) return false;
                try { wait(Math.max(1, left / 1_000_000)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            return !unanswered;
        }
    }

    /** {@code off}: the version of "not subscribed"; {@code round}: changes only when DMs are turned off. Both random. */
    private record Mark(String off, String round) {}

    private final Map<String, Set<Ticket>> open = new HashMap<>();
    // Forgotten after 12 idle hours, when full, and on a restart: then an old version no longer matches, which only
    // makes the person look again.
    private final Cache<String, Mark> marks = Caffeine.newBuilder().maximumSize(20_000).expireAfterAccess(12, TimeUnit.HOURS).build();

    static String random() { return UUID.randomUUID().toString().replace("-", ""); }

    private Mark mark(String userId) { return marks.get(userId, k -> new Mark(random(), random())); }

    /** The version of "not subscribed", good until the person's DMs are next turned on or off. */
    public String offVersion(String userId) { return mark(userId).off(); }

    /** Taken when a request arrives; a message asked for before a Turn Off is not sent after it. */
    public String round(String userId) { return mark(userId).round(); }

    void turnedOn(String userId) { marks.asMap().compute(userId, (k, m) -> new Mark(random(), m == null ? random() : m.round())); }

    /** Before the subscription goes: what was asked for while DMs were off is no longer good. */
    void turningOff(String userId) { marks.put(userId, new Mark(random(), random())); }

    /** Subscription gone: no ticket of this person passes again. Returns those whose message may be on its way. */
    List<Ticket> turnedOff(String userId) {
        List<Ticket> tickets;
        synchronized (open) { tickets = List.copyOf(open.getOrDefault(userId, Set.of())); }
        return tickets.stream().filter(Ticket::end).filter(t -> t.kind != Kind.EDIT).toList();
    }

    /** Deleting someone's data: the same, waiting a short time for what is on its way. Returns how many still are. */
    public int forget(String userId, Duration wait) {
        turningOff(userId);
        return settle(turnedOff(userId), wait);
    }

    /** The person follows only {@code kept} now: game DMs of other sections are not sent. */
    void follows(String userId, Set<FreebieSection> kept) {
        List<Ticket> tickets;
        synchronized (open) { tickets = List.copyOf(open.getOrDefault(userId, Set.of())); }
        for (Ticket t : tickets) if (t.kind == Kind.GAME && !kept.contains(t.section)) t.end();
    }

    /** Waits for {@code tickets}; returns how many have no answer from Discord yet. */
    static int settle(List<Ticket> tickets, Duration wait) {
        long deadline = System.nanoTime() + wait.toNanos();
        int left = 0;
        for (Ticket t : tickets) if (!t.awaitAnswer(deadline - System.nanoTime())) left++;
        return left;
    }

    Ticket game(String userId, FreebieSection section) { return open(new Ticket(this, userId, Kind.GAME, section, () -> true)); }
    Ticket edit(String userId) { return open(new Ticket(this, userId, Kind.EDIT, null, () -> true)); }
    /** {@code on}: DMs aren't off for everyone; asked before every attempt, so it must not read the database. */
    public Ticket consent(String userId, BooleanSupplier on) { return open(new Ticket(this, userId, Kind.CONSENT, null, on)); }

    /** A test DM asked for in {@code round}; already ended when DMs were turned off since. */
    public Ticket test(String userId, String round, BooleanSupplier on) {
        Ticket t = open(new Ticket(this, userId, Kind.TEST, null, on));
        if (!round(userId).equals(round)) t.end();
        return t;
    }

    private Ticket open(Ticket t) {
        synchronized (open) { open.computeIfAbsent(t.userId, k -> new HashSet<>()).add(t); }
        return t;
    }

    private void remove(Ticket t) {
        synchronized (open) {
            Set<Ticket> mine = open.get(t.userId);
            if (mine != null && mine.remove(t) && mine.isEmpty()) open.remove(t.userId);
        }
    }

    /** People with something open (tests: nothing is left behind). */
    int people() { synchronized (open) { return open.size(); } }
}
