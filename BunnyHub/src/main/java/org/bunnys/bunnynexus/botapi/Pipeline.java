package org.bunnys.bunnynexus.botapi;

import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Every request's path through the Bot API: in-flight permit, shape checks (section 5.1), signature (5.2), route, rate
 * limit (10.2), handler under its time budget, then the finish ({@code X-Content-Type-Options}, {@code Cache-Control},
 * {@code X-Request-Id}, ETag and 304 for public reads, metrics, access log). It never touches a socket: {@link ApiServer}
 * hands it a {@link RawRequest} and sends what comes back, and tests call it directly.
 *
 * <p>Every exception becomes a 500 with the request id in the log; nothing escapes to the server thread.
 */
public final class Pipeline {
    /** Section 2.3: requests in flight; the rest get 503 at once. */
    public static final int MAX_IN_FLIGHT = 32;
    /** Section 5.1. */
    public static final int MAX_TARGET = 2_048;
    public static final int MAX_BODY = 16 * 1024;
    public static final int MAX_HEADERS = 64;
    /** All headers together, counted as the JDK counts them (name, value, ": ", CRLF). */
    public static final int MAX_HEADER_BYTES = 16 * 1024;
    /** Section 5.1: the time budget of the public reads and {@code /health}. */
    public static final Duration READ_BUDGET = Duration.ofSeconds(2);
    /** Query parameters read per request; more is a 400. */
    static final int MAX_QUERY_PARAMS = 64;

    private static final String JSON_TYPE = "application/json";
    /** Section 9.5: the website's {@code X-Request-Id}, or one made here. */
    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What a finished request looked like, for the hourly line (section 14). */
    /** @param route the matched route pattern; null when nothing matched */
    public record Outcome(Router.Kind kind, int status, long nanos, Signatures.Failure refused, String route) {
        public Outcome(Router.Kind kind, int status, long nanos, Signatures.Failure refused) { this(kind, status, nanos, refused, null); }
    }

    private final Router router;
    private final Signatures signatures;
    private final RateLimiter limiter;
    private final Consumer<Outcome> observer;
    private final Semaphore permits;
    private final int maxPermits;
    private final Duration budget;
    private long logMinute = -1;
    private int logged;
    private final boolean accessLog;
    private final ExecutorService handlers;
    private final Clock clock;
    private final java.util.function.Function<String, Optional<org.bunnys.bunnynexus.accounts.WebSessions.Session>> sessions;
    private final WriteNonces writeNonces;
    private final java.util.function.BooleanSupplier writesOn;
    /** Shutdown: no new changes (audit finding 3). */
    private volatile boolean draining;
    /** Changes whose handler is still running, timed out or not; also the monitor {@link #drain} waits on. */
    private final java.util.concurrent.atomic.AtomicInteger writesRunning = new java.util.concurrent.atomic.AtomicInteger();

    /** Stores a write's nonce durably (section 5.2, rule 7); false when it was already stored, a replay. */
    @FunctionalInterface public interface WriteNonces { boolean claim(String nonce); }

    public Pipeline(Router router, Signatures signatures, RateLimiter limiter, Consumer<Outcome> observer, int permits, Duration budget,
                    boolean accessLog, Clock clock) {
        this(router, signatures, limiter, observer, permits, budget, accessLog, clock, token -> Optional.empty(), nonce -> true);
    }

    /**
     * @param sessions    a session token's live session (section 7.2); only called for well-formed tokens
     * @param writeNonces the durable nonce store for {@code PUT}, {@code POST} and {@code DELETE}
     */
    public Pipeline(Router router, Signatures signatures, RateLimiter limiter, Consumer<Outcome> observer, int permits, Duration budget,
                    boolean accessLog, Clock clock,
                    java.util.function.Function<String, Optional<org.bunnys.bunnynexus.accounts.WebSessions.Session>> sessions,
                    WriteNonces writeNonces) {
        this(router, signatures, limiter, observer, permits, budget, accessLog, clock, sessions, writeNonces, () -> true);
    }

    /** @param writesOn {@code BOT_API_WRITES}: false refuses every settings change with {@code writes_off} (section 11.2) */
    public Pipeline(Router router, Signatures signatures, RateLimiter limiter, Consumer<Outcome> observer, int permits, Duration budget,
                    boolean accessLog, Clock clock,
                    java.util.function.Function<String, Optional<org.bunnys.bunnynexus.accounts.WebSessions.Session>> sessions,
                    WriteNonces writeNonces, java.util.function.BooleanSupplier writesOn) {
        this.writesOn = writesOn;
        this.sessions = sessions;
        this.writeNonces = writeNonces;
        this.router = router;
        this.signatures = signatures;
        this.limiter = limiter;
        this.observer = observer;
        this.permits = new Semaphore(permits);
        this.maxPermits = permits;
        this.budget = budget;
        this.accessLog = accessLog;
        this.handlers = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("BotApiHandler-", 0).factory());
        this.clock = clock;
    }

    /**
     * Runs the pipeline and hands the response to {@code send}. The in-flight permit covers only the work after the
     * signature verifies (route, rate limit, handler): reading the body and verifying happen before it, and writing the
     * response after it, so slow senders, unsigned floods and clients that never read cannot hold the 32 permits.
     */
    public void handle(RawRequest raw, Consumer<ApiResponse> send) {
        long started = System.nanoTime();
        Headers headers = Headers.of(raw.headers());
        Context ctx = new Context(raw.method(), headers, requestId(headers));
        ApiResponse response;
        try {
            response = finish(ctx, run(raw, ctx));
        } catch (RuntimeException failure) {
            fail(ctx, failure);
            response = finish(ctx, ApiErrors.serverError());
        }
        deliver(ctx, response, send, started);
    }

    /** Requests holding a permit right now (tests: a dropped connection must not leak one). */
    int inFlight() { return maxPermits - permits.availablePermits(); }

    /** As {@link #handle(RawRequest, Consumer)}, returning the response (tests). */
    public ApiResponse handle(RawRequest raw) {
        ApiResponse[] out = new ApiResponse[1];
        handle(raw, r -> out[0] = r);
        return out[0];
    }

    public void close() { handlers.shutdownNow(); }

    private void deliver(Context ctx, ApiResponse response, Consumer<ApiResponse> send, long started) {
        try {
            send.accept(response);
        } finally {
            long nanos = System.nanoTime() - started;
            if (response.status() >= 500)
                BunnyLog.warning("[BotApi] " + response.status() + " " + ctx.method + " " + ctx.logPath() + " | request " + ctx.requestId);
            if (accessLog)
                BunnyLog.report("[BotApi] " + ctx.method + " " + ctx.logPath() + " " + response.status() + " " + nanos / 1_000_000 + "ms "
                        + ctx.requestId);
            try {
                observer.accept(new Outcome(ctx.kind, response.status(), nanos, ctx.refused, ctx.route));
            } catch (RuntimeException ignored) {
                // Statistics never break a request.
            }
        }
    }

    private void fail(Context ctx, Throwable failure) {
        BunnyLog.error("[BotApi] Request " + ctx.requestId + " failed | " + FailureDiagnostics.describe(failure));
    }

    private ApiResponse run(RawRequest raw, Context ctx) {
        // Shape (section 5.1).
        if (!Router.METHODS.contains(raw.method()))
            return ApiErrors.methodNotAllowed(String.join(", ", new TreeSet<>(Router.METHODS)));
        if (raw.target().length() > MAX_TARGET) return ApiErrors.of(414, "bad_request", "The request target is too long.");
        if (ctx.headers.count > MAX_HEADERS || ctx.headers.bytes > MAX_HEADER_BYTES)
            return ApiErrors.of(431, "bad_request", "The request headers are too large.");
        int q = raw.target().indexOf('?');
        String path = q < 0 ? raw.target() : raw.target().substring(0, q);
        if (!pathAllowed(path) || raw.target().indexOf('#') >= 0) return ApiErrors.badRequest("The path is not valid.");
        ctx.path = path;
        Optional<Map<String, List<String>>> query = parseQuery(q < 0 ? "" : raw.target().substring(q + 1));
        if (query.isEmpty()) return ApiErrors.badRequest("The query string is not valid.");
        byte[] body;
        try {
            body = raw.body().readNBytes(MAX_BODY + 1);
        } catch (IOException e) {
            return ApiErrors.badRequest("The body could not be read.");
        }
        if (body.length > MAX_BODY) return ApiErrors.of(413, "bad_request", "The body is larger than 16 KB.");
        if (body.length > 0 && !jsonType(ctx.headers.first("content-type").orElse("")))
            return ApiErrors.of(415, "bad_request", "Only application/json bodies are accepted.");

        // Signature (section 5.2): a bare 401, the reason only in the log (at most 10 lines a minute; ApiMetrics warns of bursts).
        Signatures.Result verified = signatures.authenticate(raw.method(), raw.target(), body, ctx.headers::all);
        if (verified instanceof Signatures.Refused refused) return unsigned(raw, ctx, refused.failure());

        // The global signed bucket (section 10.2), before the nonce is stored and before routing, so unknown paths count
        // too and even a leaked key cannot fill the nonce set.
        RateLimiter.Decision signedBudget = limiter.take(RateLimiter.Limit.SIGNED, "");
        if (!signedBudget.allowed()) return ApiErrors.limited(signedBudget.retryAfter());
        verified = signatures.remember((Signatures.Verified) verified);
        if (verified instanceof Signatures.Refused refused) return unsigned(raw, ctx, refused.failure());
        Optional<String> session = ((Signatures.Verified) verified).session();
        String nonce = ((Signatures.Verified) verified).nonce();

        // Route.
        Router.Result result = router.match(raw.method(), path);
        if (result instanceof Router.MethodNotAllowed(String allow)) return ApiErrors.methodNotAllowed(allow);
        if (!(result instanceof Router.Match(Router.Route route, Map<String, String> params))) return ApiErrors.notFound();
        ctx.kind = route.kind();
        ctx.route = route.pattern();

        // The writes kill switch (section 11.2), before any session lookup or rate-limit token; and no new changes while
        // the bot shuts down (running ones are drained, see drain).
        if (route.pausable() && !writesOn.getAsBoolean()) return ApiErrors.writesOff();
        if (route.change() && draining) return ApiErrors.restarting();

        // Session (section 7.2), outside the in-flight permits (audit finding 2): a MongoDB outage costs each lookup at
        // most 1.5 s and then fails fast, and never takes the slots the public reads need.
        Optional<org.bunnys.bunnynexus.accounts.WebSessions.Session> user = Optional.empty();
        if (route.session()) {
            if (session.isEmpty() || !org.bunnys.bunnynexus.accounts.WebSessions.wellFormed(session.get())) return ApiErrors.noSession();
            try {
                user = sessions.apply(session.get());
            } catch (org.bunnys.bunnynexus.accounts.StoreUnavailable down) {
                return ApiErrors.unavailable();
            }
            if (user.isEmpty()) return ApiErrors.noSession();
        }

        // In flight from here (section 2.3): the rest get 503 at once. A write that runs past its budget keeps its
        // permit until it really ends (ctx.permitHandedOff).
        if (!permits.tryAcquire()) return ApiErrors.busy("The bot is busy. Try again in a few seconds.");
        try {
            return signed(raw, ctx, route, params, path, query.get(), body, session, nonce, user);
        } finally {
            if (!ctx.permitHandedOff) permits.release();
        }
    }

    /**
     * Shutdown (audit finding 3): refuses new changes, then waits up to {@code max} for running ones to finish, so a
     * restart never cuts a write halfway. Returns how many were still running when the wait ended.
     */
    public int drain(Duration max) {
        draining = true;
        long deadline = System.nanoTime() + max.toNanos();
        synchronized (writesRunning) {
            while (writesRunning.get() > 0) {
                long left = deadline - System.nanoTime();
                if (left <= 0) break;
                try {
                    writesRunning.wait(Math.max(1, left / 1_000_000));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return writesRunning.get();
        }
    }

    /** Changes running right now (tests). */
    int writesRunning() { return writesRunning.get(); }

    private void writeEnded() {
        synchronized (writesRunning) {
            writesRunning.decrementAndGet();
            writesRunning.notifyAll();
        }
    }

    private ApiResponse unsigned(RawRequest raw, Context ctx, Signatures.Failure failure) {
        ctx.refused = failure;
        if (unsignedLogAllowed())
            BunnyLog.warning("[BotApi] 401 " + failure.name().toLowerCase(Locale.ROOT) + " | " + raw.method() + " " + ctx.logPath()
                    + " | request " + ctx.requestId);
        return ApiErrors.unsigned();
    }

    private synchronized boolean unsignedLogAllowed() {
        long minute = clock.instant().getEpochSecond() / 60;
        if (minute != logMinute) {
            logMinute = minute;
            logged = 0;
        }
        return ++logged <= ApiMetrics.UNSIGNED_BURST;
    }

    private ApiResponse signed(RawRequest raw, Context ctx, Router.Route route, Map<String, String> params, String path,
                               Map<String, List<String>> query, byte[] body, Optional<String> session, String nonce,
                               Optional<org.bunnys.bunnynexus.accounts.WebSessions.Session> user) {
        // Rate limit (section 10.2): per user on session routes, global otherwise. A user who keeps tripping the write
        // limits is blocked from writes for an hour.
        String userId = user.map(u -> u.userId()).orElse("");
        boolean userWrite = route.change() && !router.always(route);
        if (userWrite) {
            long blocked = limiter.writeBlocked(userId);
            if (blocked > 0) return ApiErrors.limited(blocked);
        }
        // Turning your own DMs off is never refused for speed: its handler limits only the calls that change nothing.
        RateLimiter.Decision decision = router.always(route) ? new RateLimiter.Decision(true, 0, 0) : limiter.take(route.limit(), userId);
        if (!decision.allowed()) {
            if (userWrite) strike(limiter, userId);
            return ApiErrors.limited(decision.retryAfter());
        }

        // Writes are never replayable (section 5.2, rule 7): the nonce is stored durably before anything runs.
        try {
            if (!raw.method().equals("GET") && !writeNonces.claim(nonce)) return unsigned(raw, ctx, Signatures.Failure.REPLAYED_WRITE);
        } catch (org.bunnys.bunnynexus.accounts.StoreUnavailable down) {
            return ApiErrors.unavailable();
        }

        // Handler under its time budget.
        ApiRequest request = new ApiRequest(raw.method(), path, params, query, body, session, ctx.requestId, clock.instant(), user);
        Duration budget = route.budget() == null ? this.budget : route.budget();
        if (route.change()) return change(ctx, route, request, budget);
        Future<ApiResponse> future = handlers.submit(() -> route.handler().handle(request));
        try {
            ApiResponse response = future.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            if (response == null) throw new IllegalStateException("Handler returned no response");
            return response;
        } catch (TimeoutException e) {
            future.cancel(true);
            BunnyLog.warning("[BotApi] " + route.pattern() + " ran past its " + budget.toMillis() + " ms budget | request " + ctx.requestId);
            return ApiErrors.busy("This took too long. Try again in a few seconds.");
        } catch (ExecutionException e) {
            return failed(ctx, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return ApiErrors.busy("The bot is shutting down.");
        }
    }

    /**
     * A change (audit finding 3): never interrupted. Past its budget the caller hears 503 {@code still_saving} while the
     * change finishes on its own (and is audited), and the permit is released only when it really ends.
     */
    private ApiResponse change(Context ctx, Router.Route route, ApiRequest request, Duration budget) {
        writesRunning.incrementAndGet();
        CompletableFuture<ApiResponse> future;
        try {
            future = CompletableFuture.supplyAsync(() -> {
                try {
                    return route.handler().handle(request);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, handlers);
        } catch (RuntimeException rejected) {
            writeEnded();
            return ApiErrors.restarting();
        }
        future.whenComplete((r, e) -> writeEnded());
        try {
            ApiResponse response = future.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            if (response == null) throw new IllegalStateException("Handler returned no response");
            return response;
        } catch (TimeoutException e) {
            ctx.permitHandedOff = true;
            String id = ctx.requestId;
            future.whenComplete((r, failure) -> {
                permits.release();
                BunnyLog.warning("[BotApi] " + route.pattern() + " finished after its " + budget.toMillis() + " ms budget with "
                        + (failure == null && r != null ? String.valueOf(r.status()) : "an error") + " | request " + id);
            });
            return ApiErrors.stillSaving();
        } catch (ExecutionException e) {
            return failed(ctx, e);
        } catch (InterruptedException e) {
            // Only this thread was interrupted; the change itself carries on.
            Thread.currentThread().interrupt();
            ctx.permitHandedOff = true;
            future.whenComplete((r, failure) -> permits.release());
            return ApiErrors.stillSaving();
        }
    }

    private ApiResponse failed(Context ctx, ExecutionException e) {
        Throwable cause = e.getCause() instanceof CompletionException c && c.getCause() != null ? c.getCause() : e.getCause();
        if (cause instanceof org.bunnys.bunnynexus.accounts.StoreUnavailable) return ApiErrors.unavailable();
        fail(ctx, cause == null ? e : cause);
        return ApiErrors.serverError();
    }

    /** Records a tripped write limit; the block itself is logged once, by user ID (section 10.2). */
    static void strike(RateLimiter limiter, String userId) {
        if (limiter.strike(userId))
            BunnyLog.warning("[BotApi] User " + userId + " tripped the write limits more than " + RateLimiter.STRIKES + " times in "
                    + RateLimiter.STRIKE_WINDOW.toMinutes() + " min; writes blocked for " + RateLimiter.BLOCKED_FOR.toMinutes() + " min.");
    }

    /** No dot segments, no doubled or encoded slashes, no encoded NUL or backslash, printable ASCII only. */
    static boolean pathAllowed(String path) {
        if (!path.startsWith("/")) return false;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '\\') return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        return !lower.contains("..") && !lower.contains("//") && !lower.contains("%2f") && !lower.contains("%5c")
                && !lower.contains("%00") && !lower.contains("%2e");
    }

    /** {@code application/json}, with no charset or {@code charset=utf-8}. */
    static boolean jsonType(String header) {
        String[] parts = header.toLowerCase(Locale.ROOT).split(";");
        if (!parts[0].strip().equals(JSON_TYPE)) return false;
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].strip();
            if (!p.startsWith("charset=") || !p.substring(8).replace("\"", "").equals("utf-8")) return false;
        }
        return true;
    }

    /** Decoded query parameters; empty when a pair is malformed or there are too many (the website sends exact queries). */
    static Optional<Map<String, List<String>>> parseQuery(String rawQuery) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (rawQuery.isEmpty()) return Optional.of(out);
        String[] pairs = rawQuery.split("&", -1);
        if (pairs.length > MAX_QUERY_PARAMS) return Optional.empty();
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (pair.isEmpty() || eq == 0) return Optional.empty();
            try {
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                if (name.indexOf('�') >= 0 || value.indexOf('�') >= 0) return Optional.empty();
                out.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
        out.replaceAll((k, v) -> List.copyOf(v));
        return Optional.of(out);
    }

    private static String requestId(Headers headers) {
        Optional<String> sent = headers.first("x-request-id").filter(id -> REQUEST_ID.matcher(id).matches());
        if (sent.isPresent()) return sent.get();
        byte[] b = new byte[8];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    // ---- finish ----

    ApiResponse finish(Context ctx, ApiResponse r) {
        List<Map.Entry<String, String>> headers = new ArrayList<>(r.headers());
        headers.add(Map.entry("X-Content-Type-Options", "nosniff"));
        headers.add(Map.entry("Cache-Control", r.caching().header));
        headers.add(Map.entry("X-Request-Id", ctx.requestId));
        byte[] body = r.bodyUnsafe();
        if (r.caching() == ApiResponse.Caching.PUBLIC && r.status() == 200) {
            String etag = etag(body);
            headers.add(Map.entry("ETag", etag));
            if (ctx.method.equals("GET") && matches(ctx.headers.first("if-none-match").orElse(null), etag))
                return r.finished(304, new byte[0], headers);
        }
        if (r.contentType() != null) headers.add(Map.entry("Content-Type", r.contentType()));
        return r.finished(r.status(), body, headers);
    }

    /** A strong ETag: the first 16 bytes of the body's SHA-256, base64url. */
    static String etag(byte[] body) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(body);
            return "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(hash, 16)) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean matches(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null) return false;
        for (String tag : ifNoneMatch.split(",")) {
            String t = tag.strip();
            if (t.equals("*")) return true;
            if (t.startsWith("W/")) t = t.substring(2);
            if (t.equals(etag)) return true;
        }
        return false;
    }

    /** A request's details as the pipeline learns them. */
    static final class Context {
        final String method;
        final Headers headers;
        final String requestId;
        String path;
        Router.Kind kind;
        /** The matched route pattern, for the hourly line (logins). */
        String route;
        Signatures.Failure refused;
        /** A change ran past its budget and releases the permit itself when it ends. */
        boolean permitHandedOff;

        Context(String method, Headers headers, String requestId) { this.method = method; this.headers = headers; this.requestId = requestId; }

        /** Section 9.5: the path without the query string, cut short so a long address cannot flood the log. */
        String logPath() {
            return path == null ? "-" : path.length() > 200 ? path.substring(0, 200) + "…" : path;
        }
    }

    /** Request headers with lower-case names, how many there were, and their size. */
    record Headers(Map<String, List<String>> values, int count, long bytes) {
        static Headers of(Map<String, List<String>> raw) {
            Map<String, List<String>> out = new HashMap<>();
            int count = 0;
            long bytes = 0;
            for (var e : raw.entrySet()) {
                if (e.getKey() == null) continue;
                String name = e.getKey().toLowerCase(Locale.ROOT);
                for (String v : e.getValue()) {
                    count++;
                    bytes += name.length() + (v == null ? 0 : v.length()) + 4;
                    out.computeIfAbsent(name, k -> new ArrayList<>()).add(v == null ? "" : v);
                }
            }
            return new Headers(out, count, bytes);
        }

        List<String> all(String name) { return values.getOrDefault(name, List.of()); }
        Optional<String> first(String name) { var v = all(name); return v.isEmpty() ? Optional.empty() : Optional.of(v.getFirst()); }
    }
}
