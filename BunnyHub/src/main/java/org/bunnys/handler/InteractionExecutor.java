package org.bunnys.handler;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.bunnys.utils.BunnyLog;

/**
 * Bounded FIFO work per key, with round-robin scheduling between ready keys. Workers start on demand, up to the
 * worker count, and exit after {@link #DEFAULT_IDLE_TIMEOUT} without work, so an idle bot keeps no worker threads.
 */
public final class InteractionExecutor extends AbstractExecutorService implements AutoCloseable {
    private record Job(Runnable action, long enqueuedAt) {}
    private static final class Lane {
        final Object key;
        final ArrayDeque<Job> jobs = new ArrayDeque<>();
        boolean running;
        boolean last;
        Lane(Object key) { this.key = key; }
    }
    public record Snapshot(int capacity, int active, int queued, int keys, long accepted,
                           long completed, long failed, long rejected, long abandoned,
                           double averageQueueWaitMillis, double maxQueueWaitMillis, double oldestQueuedMillis) {}

    /** How long a worker waits for work before it exits; a later submission starts a new one. */
    public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofSeconds(60);

    private final Object monitor = new Object();
    private final Map<Object, Lane> lanes = new HashMap<>();
    private final ArrayDeque<Lane> ready = new ArrayDeque<>();
    private final Set<Thread> workers = new HashSet<>();
    private final String name;
    private final int maxWorkers;
    private final long idleTimeoutNanos;
    private final int capacity;
    private final int perUserCapacity;
    private boolean shutdown;
    private boolean stopNow;
    private int active, queued, liveWorkers, workerNumber;
    private long accepted, completed, failed, rejected, abandoned, started, totalWaitNanos, maxWaitNanos;

    public InteractionExecutor() { this(24, 100); }
    public InteractionExecutor(int workers, int queueCapacity) { this("BunnyCommand", workers, queueCapacity); }

    public InteractionExecutor(String name, int workerCount, int queueCapacity) {
        this(name, workerCount, queueCapacity, Math.addExact(workerCount, queueCapacity));
    }

    /** Limit includes a user's running action and all waiting actions. */
    public InteractionExecutor(String name, int workerCount, int queueCapacity, int perUserCapacity) {
        this(name, workerCount, queueCapacity, perUserCapacity, DEFAULT_IDLE_TIMEOUT);
    }

    /** {@code idleTimeout}: how long a worker without work stays alive before it exits. */
    public InteractionExecutor(String name, int workerCount, int queueCapacity, int perUserCapacity, Duration idleTimeout) {
        if (workerCount < 1 || queueCapacity < 1) throw new IllegalArgumentException("Worker and queue sizes must be positive.");
        if (perUserCapacity < 1) throw new IllegalArgumentException("Per-user capacity must be positive.");
        if (idleTimeout == null || idleTimeout.isNegative() || idleTimeout.isZero())
            throw new IllegalArgumentException("Idle timeout must be positive.");
        this.name = Objects.requireNonNull(name, "name");
        this.perUserCapacity = perUserCapacity;
        this.maxWorkers = workerCount;
        this.idleTimeoutNanos = idleTimeout.toNanos();
        capacity = Math.addExact(workerCount, queueCapacity);
    }

    /** Worker threads currently alive (running, or waiting for work until their idle timeout). */
    public int liveWorkers() { synchronized (monitor) { return liveWorkers; } }

    public ExecutorService executor() { return this; }

    /** Serializes accepted work for exactly this user, without locking a worker while it waits. */
    public void submit(String userId, Runnable action) {
        enqueue(Objects.requireNonNull(userId, "userId"), action);
    }

    /**
     * Runs after what this user already has waiting, and refuses everything that arrives until it is done: nothing of the
     * user's runs behind it that was asked for before it ended.
     */
    public void submitLast(String userId, Runnable action) {
        synchronized (monitor) {
            enqueue(Objects.requireNonNull(userId, "userId"), action);
            lanes.get(userId).last = true;
        }
    }

    /** Independent work remains bounded too; this accessor cannot bypass admission limits. */
    @Override public void execute(Runnable action) { enqueue(new Object(), action); }

    private void enqueue(Object key, Runnable action) {
        Objects.requireNonNull(action, "action");
        synchronized (monitor) {
            if (shutdown || active + queued >= capacity) {
                rejected++;
                throw new RejectedExecutionException(shutdown ? "Executor is shut down." : "Interaction capacity reached.");
            }
            Lane lane = lanes.get(key);
            if (lane != null && lane.last) {
                rejected++;
                throw new RejectedExecutionException("This user's data is being deleted.");
            }
            if (key instanceof String && lane != null && lane.jobs.size() + (lane.running ? 1 : 0) >= perUserCapacity) {
                rejected++;
                throw new RejectedExecutionException("Per-user interaction capacity reached.");
            }
            if (lane == null) {
                lane = new Lane(key);
                lanes.put(key, lane);
                ready.addLast(lane);
            }
            lane.jobs.addLast(new Job(action, System.nanoTime()));
            queued++;
            accepted++;
            // Start a worker when every live worker is busy or already claimed by another ready key.
            if (liveWorkers < maxWorkers && liveWorkers - active < ready.size()) startWorker();
            monitor.notifyAll();
        }
    }

    /** Caller holds the monitor. */
    private void startWorker() {
        Thread worker = Thread.ofPlatform().name(name + "-" + workerNumber++).unstarted(this::runWorker);
        workers.add(worker);
        liveWorkers++;
        try { worker.start(); }
        catch (Throwable failure) { workers.remove(worker); liveWorkers--; throw failure; }
    }

    private void runWorker() {
        try {
            while (true) {
                Lane lane;
                Job job;
                synchronized (monitor) {
                    long idleSince = System.nanoTime();
                    while (ready.isEmpty() && !stopNow && !(shutdown && active + queued == 0)) {
                        long left = idleTimeoutNanos - (System.nanoTime() - idleSince);
                        if (left <= 0) return; // Idle too long: exit; the next submission starts a new worker.
                        try { TimeUnit.NANOSECONDS.timedWait(monitor, left); }
                        catch (InterruptedException ignored) { /* Recheck shutdown state. */ }
                    }
                    if (stopNow || (shutdown && active + queued == 0)) return;
                    lane = ready.removeFirst();
                    job = lane.jobs.removeFirst();
                    lane.running = true;
                    queued--;
                    active++;
                    long wait = System.nanoTime() - job.enqueuedAt();
                    totalWaitNanos += wait;
                    maxWaitNanos = Math.max(maxWaitNanos, wait);
                    started++;
                }
                boolean crashed = false;
                try { job.action().run(); }
                catch (Throwable error) {
                    crashed = true;
                    BunnyLog.error("Background action failed", error);
                } finally {
                    synchronized (monitor) {
                        active--;
                        lane.running = false;
                        completed++;
                        if (crashed) failed++;
                        if (lane.jobs.isEmpty()) lanes.remove(lane.key);
                        else ready.addLast(lane);
                        monitor.notifyAll();
                    }
                    // An individual task must not leave a recycled worker interrupted.
                    Thread.interrupted();
                }
            }
        } finally {
            synchronized (monitor) { liveWorkers--; workers.remove(Thread.currentThread()); monitor.notifyAll(); }
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            long now = System.nanoTime(), oldest = 0;
            for (Lane lane : lanes.values())
                if (!lane.jobs.isEmpty()) oldest = Math.max(oldest, now - lane.jobs.getFirst().enqueuedAt());
            return new Snapshot(capacity, active, queued, lanes.size(), accepted, completed, failed, rejected, abandoned,
                    started == 0 ? 0 : totalWaitNanos / 1_000_000.0 / started, maxWaitNanos / 1_000_000.0, oldest / 1_000_000.0);
        }
    }

    @Override public void shutdown() {
        synchronized (monitor) { shutdown = true; monitor.notifyAll(); }
    }

    @Override public List<Runnable> shutdownNow() {
        List<Runnable> pending = new ArrayList<>();
        synchronized (monitor) {
            shutdown = true;
            stopNow = true;
            for (Lane lane : lanes.values()) {
                for (Job job : lane.jobs) pending.add(job.action());
                lane.jobs.clear();
            }
            ready.clear();
            lanes.clear();
            abandoned += queued;
            queued = 0;
            monitor.notifyAll();
        }
        for (Runnable action : pending) if (action instanceof Future<?> future) future.cancel(false);
        List<Thread> live;
        synchronized (monitor) { live = List.copyOf(workers); }
        live.forEach(Thread::interrupt);
        return pending;
    }

    @Override public boolean isShutdown() { synchronized (monitor) { return shutdown; } }
    @Override public boolean isTerminated() { synchronized (monitor) { return shutdown && liveWorkers == 0; } }
    @Override public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        long remaining = unit.toNanos(timeout), start = System.nanoTime();
        synchronized (monitor) {
            while (!(shutdown && liveWorkers == 0)) {
                if (remaining <= 0) return false;
                TimeUnit.NANOSECONDS.timedWait(monitor, remaining);
                remaining = unit.toNanos(timeout) - (System.nanoTime() - start);
            }
            return true;
        }
    }

    @Override public void close() {
        shutdown();
        try {
            if (!awaitTermination(Duration.ofSeconds(15).toMillis(), TimeUnit.MILLISECONDS)) {
                int dropped = shutdownNow().size();
                BunnyLog.warning("Worker shutdown timed out; cancelled " + dropped + " queued actions.");
            }
        } catch (InterruptedException error) {
            shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
