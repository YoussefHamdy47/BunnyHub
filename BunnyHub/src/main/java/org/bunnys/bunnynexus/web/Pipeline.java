package org.bunnys.bunnynexus.web;

import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * Every request's path through the website, in the order of section 4.3: permit, host, shape checks, client IP, rate
 * limit, route, handler under a time budget, then the finish (security headers, {@code X-Request-Id}, caching,
 * ETag/304, gzip, metrics, access log). It never touches a socket: {@link WebServer} hands it a {@link RawRequest}
 * and sends what comes back, and tests call it directly.
 *
 * <p>Every exception becomes a 500 page with the request id; nothing escapes to the server thread.
 */
public final class Pipeline {
    // Section 4.1 and 4.2.
    public static final int MAX_IN_FLIGHT = 32;
    public static final int MAX_TARGET = 2_048;
    public static final int MAX_HEADER_BYTES = 16 * 1024;
    public static final int MAX_BODY = 16 * 1024;
    public static final int MAX_FIELDS = 64;
    public static final Duration PAGE_BUDGET = Duration.ofSeconds(2);
    public static final int BUSY_RETRY_SECONDS = 5;
    /** Section 4.4: gzip only bodies of at least 1 KB. */
    public static final int GZIP_MIN = 1024;
    /** Query parameters read per request; the rest are ignored like any unknown parameter. */
    static final int MAX_QUERY_PARAMS = 64;

    static final Set<String> METHODS = Set.of("GET", "HEAD", "POST");
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final Pattern RAILWAY_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final Pattern SAFE_QUERY = Pattern.compile("[A-Za-z0-9._~%&=+-]{0,512}");
    private static final Pattern RAILWAY_HOST = Pattern.compile("[a-z0-9-]{1,63}\\.up\\.railway\\.app");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What a finished request looked like, for the hourly summary and {@code WebStats} (section 11). */
    public record Outcome(Router.RouteClass routeClass, String route, String path, Map<String, List<String>> query,
                          int status, long nanos, boolean gzipped) {}

    /** Builds the error body for a status (an HTML page, or JSON for the API). */
    public interface Errors {
        WebResponse page(int status, String message, String requestId);
        WebResponse api(int status, String error, String requestId);
        /** The 429 (section 9.3): prepared once, so refusing a request costs no rendering. */
        WebResponse limited(boolean api, long retryAfter);
    }

    private final WebConfig config;
    private final Router router;
    private final RateLimiter limiter;
    private final ClientIp clientIp;
    private final Errors errors;
    private final Consumer<Outcome> observer;
    private final Semaphore permits;
    private final Duration budget;
    private final ExecutorService handlers;
    private final Clock clock;

    public Pipeline(WebConfig config, Router router, RateLimiter limiter, ClientIp clientIp, Errors errors,
                    Consumer<Outcome> observer, int permits, Duration budget, Clock clock) {
        this.config = config;
        this.router = router;
        this.limiter = limiter;
        this.clientIp = clientIp;
        this.errors = errors;
        this.observer = observer;
        this.permits = new Semaphore(permits);
        this.budget = budget;
        this.handlers = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("BunnyWebHandler-", 0).factory());
        this.clock = clock;
    }

    /** Runs the pipeline and hands the response to {@code send} while still holding the request's permit. */
    public void handle(RawRequest raw, Consumer<WebResponse> send) {
        long started = System.nanoTime();
        String requestId = requestId(raw);
        Headers headers = Headers.of(raw.headers());
        Context ctx = new Context(raw.method(), headers, requestId);
        if (!permits.tryAcquire()) {
            var busy = finish(ctx, errorFor(ctx, 503, "The site is busy. Try again in a few seconds.", "busy")
                    .header("Retry-After", String.valueOf(BUSY_RETRY_SECONDS)));
            deliver(ctx, busy, send, started);
            return;
        }
        try {
            WebResponse response;
            try {
                response = finish(ctx, run(raw, ctx));
            } catch (RuntimeException failure) {
                fail(ctx, failure);
                response = finish(ctx, errorFor(ctx, 500, "Something went wrong on our side.", "server_error"));
            }
            deliver(ctx, response, send, started);
        } finally {
            permits.release();
        }
    }

    /** As {@link #handle(RawRequest, Consumer)}, returning the response (tests). */
    public WebResponse handle(RawRequest raw) {
        WebResponse[] out = new WebResponse[1];
        handle(raw, r -> out[0] = r);
        return out[0];
    }

    public void close() { handlers.shutdownNow(); }

    private void deliver(Context ctx, WebResponse response, Consumer<WebResponse> send, long started) {
        try {
            send.accept(response);
        } finally {
            long nanos = System.nanoTime() - started;
            if (response.status() >= 500)
                BunnyLog.warning("[Web] " + response.status() + " " + ctx.method + " " + ctx.logPath() + " | request " + ctx.requestId
                        + (ctx.client == null ? "" : " | client " + ctx.client.logged()));
            else if (response.status() == 429 && ctx.client != null && config.accessLog())
                BunnyLog.report("[Web] 429 " + ctx.logPath() + " | client " + ctx.client.logged());
            if (config.accessLog())
                BunnyLog.report("[Web] " + ctx.method + " " + ctx.logPath() + " " + response.status() + " " + nanos / 1_000_000 + "ms "
                        + response.bodyLength() + "B " + ctx.requestId + " " + (ctx.routeClass == null ? "-" : ctx.routeClass.name().toLowerCase(Locale.ROOT)));
            try {
                observer.accept(new Outcome(ctx.routeClass, ctx.route, ctx.path, ctx.query, response.status(), nanos,
                        response.headerValue("Content-Encoding") != null));
            } catch (RuntimeException ignored) {
                // Statistics never break a request.
            }
        }
    }

    private void fail(Context ctx, Throwable failure) {
        BunnyLog.error("[Web] Request " + ctx.requestId + " failed | " + FailureDiagnostics.describe(failure));
    }

    // ---- steps 2 to 9 ----

    private WebResponse run(RawRequest raw, Context ctx) {
        // 2. Host (section 3.1).
        List<String> hosts = ctx.headers.all("host");
        if (hosts.size() != 1) return errorFor(ctx, 400, "Bad request.", "bad_request");
        String host = hosts.getFirst().strip().toLowerCase(Locale.ROOT);
        HostKind kind = hostKind(host);
        if (kind == HostKind.UNKNOWN) return WebResponse.empty(404);

        // 3. Shape checks (section 4.1).
        if (!METHODS.contains(raw.method()))
            return errorFor(ctx, 405, "That method is not allowed.", "method_not_allowed").header("Allow", "GET, HEAD, POST");
        if (raw.target().length() > MAX_TARGET) return errorFor(ctx, 414, "That address is too long.", "uri_too_long");
        if (ctx.headers.bytes > MAX_HEADER_BYTES) return errorFor(ctx, 431, "The request headers are too large.", "headers_too_large");
        if (!raw.target().startsWith("/")) return errorFor(ctx, 400, "Bad request.", "bad_request");
        int q = raw.target().indexOf('?');
        String path = q < 0 ? raw.target() : raw.target().substring(0, q);
        String rawQuery = q < 0 ? "" : raw.target().substring(q + 1);
        int hash = rawQuery.indexOf('#');
        if (hash >= 0) rawQuery = rawQuery.substring(0, hash);
        if (!pathAllowed(path)) return errorFor(ctx, 400, "Bad request.", "bad_request");
        ctx.path = path;
        String keptQuery = SAFE_QUERY.matcher(rawQuery).matches() && !rawQuery.isEmpty() ? "?" + rawQuery : "";
        if (kind == HostKind.RAILWAY) return WebResponse.redirect(308, config.link(path) + keptQuery);
        if (path.length() > 1 && path.endsWith("/"))
            return WebResponse.redirect(308, path.substring(0, path.length() - 1) + keptQuery);
        ctx.query = parseQuery(rawQuery);
        Map<String, String> form = Map.of();
        if (raw.method().equals("POST")) {
            String type = ctx.headers.first("content-type").orElse("").toLowerCase(Locale.ROOT);
            if (!formType(type)) return errorFor(ctx, 415, "Only form posts are accepted.", "unsupported_media_type");
            byte[] body;
            try {
                body = raw.body().readNBytes(MAX_BODY + 1);
            } catch (IOException e) {
                return errorFor(ctx, 400, "Bad request.", "bad_request");
            }
            if (body.length > MAX_BODY) return errorFor(ctx, 413, "That form is too large.", "payload_too_large");
            Optional<Map<String, String>> parsed = parseForm(body);
            if (parsed.isEmpty()) return errorFor(ctx, 400, "Bad request.", "bad_request");
            form = parsed.get();
        }

        // 4. Client IP (section 9.1).
        ctx.client = clientIp.resolve(name -> ctx.headers.first(name).orElse(null), raw.remote());

        // 5. Rate limit by class, before routing: a 429 costs no rendering (section 9.3).
        ctx.routeClass = classOf(path);
        RateLimiter.Decision decision = switch (ctx.routeClass) {
            case API -> limiter.take(RateLimiter.Limit.API, ctx.client.key(), 1);
            case HEALTH -> limiter.take(RateLimiter.Limit.HEALTH, ctx.client.key(), 1);
            case ASSET -> limiter.take(RateLimiter.Limit.PAGE, ctx.client.key(), 0.1);
            case PAGE -> limiter.take(RateLimiter.Limit.PAGE, ctx.client.key(), 1);
        };
        if (!decision.allowed()) return limited(ctx, decision);

        // 6. Route.
        Router.Result result = router.match(raw.method(), path);
        if (result instanceof Router.MethodNotAllowed(String allow))
            return errorFor(ctx, 405, "That method is not allowed here.", "method_not_allowed").header("Allow", allow);
        if (!(result instanceof Router.Match(Router.Route route, Map<String, String> params)))
            return errorFor(ctx, 404, "There is no page at this address.", "not_found");
        ctx.route = route.pattern();
        ctx.routeClass = route.routeClass();

        // 7 and 8 (session, CSRF) belong to the dashboard host, phase 2.
        // 9. Handler under its time budget (section 4.2).
        WebRequest request = new WebRequest(raw.method(), path, params, ctx.query, ctx.headers.firstValues(), form,
                ctx.client.key(), ctx.requestId, clock.instant());
        Future<WebResponse> future = handlers.submit(() -> route.handler().handle(request));
        try {
            WebResponse response = future.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            if (response == null) throw new IllegalStateException("Handler returned no response");
            return response;
        } catch (TimeoutException e) {
            future.cancel(true);
            BunnyLog.warning("[Web] " + route.pattern() + " ran past its " + budget.toMillis() + " ms budget | request " + ctx.requestId);
            return errorFor(ctx, 503, "This took too long. Try again in a few seconds.", "timeout")
                    .header("Retry-After", String.valueOf(BUSY_RETRY_SECONDS));
        } catch (ExecutionException e) {
            fail(ctx, e.getCause() == null ? e : e.getCause());
            return errorFor(ctx, 500, "Something went wrong on our side.", "server_error");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return errorFor(ctx, 503, "The site is shutting down.", "unavailable");
        }
    }

    private WebResponse limited(Context ctx, RateLimiter.Decision d) {
        WebResponse r = errors.limited(ctx.routeClass == Router.RouteClass.API, d.retryAfter())
                .header("Retry-After", String.valueOf(d.retryAfter()));
        if (ctx.routeClass == Router.RouteClass.API)
            r = r.header("RateLimit-Limit", String.valueOf(d.limit())).header("RateLimit-Remaining", String.valueOf(d.remaining()))
                    .header("RateLimit-Reset", String.valueOf(d.reset()));
        return r.caching(WebResponse.Caching.NO_STORE);
    }

    private WebResponse errorFor(Context ctx, int status, String message, String apiError) {
        boolean api = ctx.routeClass == Router.RouteClass.API || (ctx.path != null && ctx.path.startsWith("/api/"));
        return (api ? errors.api(status, apiError, ctx.requestId) : errors.page(status, message, ctx.requestId))
                .caching(WebResponse.Caching.NO_STORE);
    }

    enum HostKind { PUBLIC, RAILWAY, UNKNOWN }

    HostKind hostKind(String host) {
        String name = host, portText = null;
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            if (end < 0) return HostKind.UNKNOWN;
            name = host.substring(0, end + 1);
            String rest = host.substring(end + 1);
            if (!rest.isEmpty()) {
                if (!rest.startsWith(":")) return HostKind.UNKNOWN;
                portText = rest.substring(1);
            }
        } else {
            int colon = host.indexOf(':');
            if (colon >= 0) {
                if (host.indexOf(':', colon + 1) >= 0) return HostKind.UNKNOWN;
                name = host.substring(0, colon);
                portText = host.substring(colon + 1);
            }
        }
        int port = -1;
        if (portText != null) {
            if (!portText.matches("[0-9]{1,5}")) return HostKind.UNKNOWN;
            port = Integer.parseInt(portText);
        }
        if (name.equals(config.publicUrl().getHost()) && (port == -1 ? defaultPort() : port) == config.publicPort())
            return HostKind.PUBLIC;
        if (RAILWAY_HOST.matcher(name).matches()) return HostKind.RAILWAY;
        return HostKind.UNKNOWN;
    }

    private int defaultPort() { return config.publicUrl().getScheme().equals("https") ? 443 : 80; }

    /** Section 4.1: no dot segments, no doubled or encoded slashes, no encoded NUL or backslash, printable ASCII only. */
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

    static Router.RouteClass classOf(String path) {
        if (path.startsWith("/api/")) return Router.RouteClass.API;
        if (path.equals("/healthz")) return Router.RouteClass.HEALTH;
        if (path.startsWith("/assets/") || path.equals("/favicon.ico")) return Router.RouteClass.ASSET;
        return Router.RouteClass.PAGE;
    }

    private static boolean formType(String type) {
        String[] parts = type.split(";");
        if (!parts[0].strip().equals(FORM)) return false;
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].strip();
            if (p.startsWith("charset=") && !p.substring(8).replace("\"", "").equalsIgnoreCase("utf-8")) return false;
        }
        return true;
    }

    /** UTF-8 only; at most 64 fields; the first value of a repeated field wins. Empty when malformed. */
    static Optional<Map<String, String>> parseForm(byte[] body) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            return Optional.empty();
        }
        Map<String, String> fields = new LinkedHashMap<>();
        if (text.isEmpty()) return Optional.of(fields);
        String[] pairs = text.split("&", -1);
        if (pairs.length > MAX_FIELDS) return Optional.empty();
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            try {
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                if (!utf8RoundTrips(name) || !utf8RoundTrips(value)) return Optional.empty();
                fields.putIfAbsent(name, value);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
        return Optional.of(fields);
    }

    /** Percent-decoding replaces bad UTF-8 with U+FFFD silently; refuse that instead. */
    private static boolean utf8RoundTrips(String decoded) { return decoded.indexOf('�') < 0; }

    /** Decoded query parameters; malformed pairs are skipped, and only the first 64 pairs are read. */
    static Map<String, List<String>> parseQuery(String rawQuery) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (rawQuery.isEmpty()) return out;
        String[] pairs = rawQuery.split("&");
        for (int i = 0; i < pairs.length && i < MAX_QUERY_PARAMS; i++) {
            String pair = pairs[i];
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            try {
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                out.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
            } catch (IllegalArgumentException ignored) {
                // A broken pair is ignored like an unknown parameter.
            }
        }
        out.replaceAll((k, v) -> List.copyOf(v));
        return out;
    }

    private static String requestId(RawRequest raw) {
        for (var e : raw.headers().entrySet())
            if (e.getKey().equalsIgnoreCase("X-Railway-Request-Id") && !e.getValue().isEmpty()
                    && RAILWAY_ID.matcher(e.getValue().getFirst()).matches())
                return e.getValue().getFirst();
        byte[] b = new byte[8];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    // ---- step 10: finish ----

    WebResponse finish(Context ctx, WebResponse r) {
        boolean api = ctx.routeClass == Router.RouteClass.API || (ctx.path != null && ctx.path.startsWith("/api/"));
        List<Map.Entry<String, String>> headers = new ArrayList<>(r.headers());
        SecurityHeaders.apply(headers, api);
        headers.add(Map.entry("X-Request-Id", ctx.requestId));
        headers.add(Map.entry("Cache-Control", r.caching().header));
        if (api && (ctx.method.equals("GET") || ctx.method.equals("HEAD"))) headers.add(Map.entry("Access-Control-Allow-Origin", "*"));
        byte[] body = r.bodyUnsafe();
        int status = r.status();
        boolean compressible = r.caching().gzip && compressible(r.contentType());
        if (compressible) headers.add(Map.entry("Vary", "Accept-Encoding"));
        boolean gzip = compressible && status == 200 && body.length >= GZIP_MIN && acceptsGzip(ctx.headers.first("accept-encoding").orElse(""));
        String etag = r.etag() == null ? null : gzip ? r.etag().substring(0, r.etag().length() - 1) + "-gz\"" : r.etag();
        if (etag != null && status == 200) {
            headers.add(Map.entry("ETag", etag));
            if (matches(ctx.headers.first("if-none-match").orElse(null), etag)) {
                headers.removeIf(h -> h.getKey().equalsIgnoreCase("Content-Encoding"));
                return r.finished(304, new byte[0], headers);
            }
        }
        if (gzip) {
            body = r.gzipBody() != null ? r.gzipBody() : gzip(body);
            headers.add(Map.entry("Content-Encoding", "gzip"));
        }
        if (r.contentType() != null && status != 304) headers.add(Map.entry("Content-Type", r.contentType()));
        return r.finished(status, body, headers);
    }

    private static boolean compressible(String type) {
        if (type == null) return false;
        return type.startsWith("text/") || type.startsWith("application/json") || type.startsWith("application/xml")
                || type.startsWith("application/javascript") || type.startsWith("image/svg+xml");
    }

    static boolean acceptsGzip(String header) {
        for (String part : header.split(",")) {
            String[] bits = part.strip().split(";");
            if (!bits[0].strip().equalsIgnoreCase("gzip")) continue;
            for (int i = 1; i < bits.length; i++) {
                String b = bits[i].strip().replace(" ", "");
                if (b.equals("q=0") || b.matches("q=0\\.0{0,3}")) return false;
            }
            return true;
        }
        return false;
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

    static byte[] gzip(byte[] body) {
        var out = new ByteArrayOutputStream(body.length / 3 + 64);
        try (var z = new GZIPOutputStream(out)) {
            z.write(body);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** A request's details as the pipeline learns them. */
    static final class Context {
        final String method;
        final Headers headers;
        final String requestId;
        String path;
        Map<String, List<String>> query = Map.of();
        ClientIp.Client client;
        Router.RouteClass routeClass;
        String route;

        Context(String method, Headers headers, String requestId) { this.method = method; this.headers = headers; this.requestId = requestId; }

        /** Section 8.7: the path without the query string, cut short so a long address cannot flood the log. */
        String logPath() {
            return path == null ? "-" : path.length() > 200 ? path.substring(0, 200) + "…" : path;
        }
    }

    /** Request headers with lower-case names, and their total size as the server counts it (name, value, ": ", CRLF). */
    record Headers(Map<String, List<String>> values, int bytes) {
        static Headers of(Map<String, List<String>> raw) {
            Map<String, List<String>> out = new HashMap<>();
            int bytes = 0;
            for (var e : raw.entrySet()) {
                if (e.getKey() == null) continue;
                String name = e.getKey().toLowerCase(Locale.ROOT);
                for (String v : e.getValue()) {
                    bytes += name.length() + v.length() + 4;
                    out.computeIfAbsent(name, k -> new ArrayList<>()).add(v);
                }
            }
            return new Headers(out, bytes);
        }

        List<String> all(String name) { return values.getOrDefault(name, List.of()); }
        Optional<String> first(String name) { var v = all(name); return v.isEmpty() ? Optional.empty() : Optional.of(v.getFirst()); }

        Map<String, String> firstValues() {
            Map<String, String> out = new HashMap<>();
            values.forEach((k, v) -> { if (!v.isEmpty()) out.put(k, v.getFirst()); });
            return out;
        }
    }

    /** True when a stored URL can be sent as a redirect target: absolute https with a host. */
    static boolean redirectable(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null;
    }
}
