package org.bunnys.bunnynexus.botapi;

import java.util.*;
import java.util.function.Predicate;

/**
 * Matches a method and a path against route patterns such as {@code /internal/v1/guilds/{guildId}}. Matching is
 * case-sensitive; every path parameter must pass its validator, so a handler never sees a malformed id. Each route
 * names its kind (for the hourly line) and its rate-limit class (section 10.2).
 */
public final class Router {
    /** What a route does, for the hourly {@code [BotApi]} line (section 14). */
    public enum Kind { PUBLIC, SESSION, WRITE }

    /** Section 5.1. */
    public static final Set<String> METHODS = Set.of("GET", "PUT", "POST", "DELETE");

    @FunctionalInterface public interface Handler { ApiResponse handle(ApiRequest request) throws Exception; }

    /**
     * @param session the route needs a live session ({@code no_session} without one), and its rate limit is per user
     * @param budget  the handler's time budget; null for the pipeline's default (section 5.1)
     * @param change  the route changes something: never interrupted, write limits and strikes apply, refused while the bot shuts down
     * @param pausable refused with {@code writes_off} while {@code BOT_API_WRITES=false}; every change but deleting your own data
     */
    public record Route(String method, String pattern, Kind kind, RateLimiter.Limit limit, Handler handler, List<String> segments,
                        boolean session, java.time.Duration budget, boolean change, boolean pausable) {
        int literals() { return (int) segments.stream().filter(s -> !s.startsWith("{")).count(); }
    }

    public sealed interface Result permits Match, NotFound, MethodNotAllowed {}
    public record Match(Route route, Map<String, String> params) implements Result {}
    public record NotFound() implements Result {}
    /** The path exists but not for this method; {@code allow} is the {@code Allow} header. */
    public record MethodNotAllowed(String allow) implements Result {}

    private final List<Route> routes = new ArrayList<>();
    private final Map<String, Predicate<String>> validators = new HashMap<>();

    /** Every {@code {name}} parameter must pass {@code valid}; register before adding routes that use it. */
    public Router param(String name, Predicate<String> valid) {
        validators.put(name, Objects.requireNonNull(valid));
        return this;
    }

    public Router get(String pattern, Kind kind, RateLimiter.Limit limit, Handler handler) { return add("GET", pattern, kind, limit, handler); }

    public Router add(String method, String pattern, Kind kind, RateLimiter.Limit limit, Handler handler) {
        return add(method, pattern, kind, limit, false, null, handler);
    }

    /** A route that needs a live session; its rate limit is keyed by the session's user (section 10.2). */
    public Router session(String method, String pattern, Kind kind, RateLimiter.Limit limit, java.time.Duration budget, Handler handler) {
        return add(method, pattern, kind, limit, true, budget, handler);
    }

    /** A settings change: a session route of kind {@link Kind#WRITE} that the writes kill switch turns off (section 11.2). */
    public Router change(String method, String pattern, RateLimiter.Limit limit, java.time.Duration budget, Handler handler) {
        return add(method, pattern, Kind.WRITE, limit, true, budget, true, handler);
    }

    /**
     * A change the writes kill switch never blocks: deleting your own data (section 12.2) must work during maintenance too.
     */
    public Router unpausableChange(String method, String pattern, RateLimiter.Limit limit, java.time.Duration budget, Handler handler) {
        add(method, pattern, Kind.WRITE, limit, true, budget, true, handler);
        Route added = routes.stream().filter(r -> r.method().equals(method) && r.pattern().equals(pattern)).findFirst().orElseThrow();
        routes.set(routes.indexOf(added), new Route(added.method(), added.pattern(), added.kind(), added.limit(), added.handler(), added.segments(),
                added.session(), added.budget(), true, false));
        return this;
    }

    /**
     * As {@link #unpausableChange}, and a user blocked from changing settings may still do it (turning their own DMs off).
     * The pipeline takes no token for it: the handler applies {@code limit} itself, only when nothing would be turned off.
     */
    public Router alwaysChange(String method, String pattern, RateLimiter.Limit limit, java.time.Duration budget, Handler handler) {
        unpausableChange(method, pattern, limit, budget, handler);
        always.add(method + " " + pattern);
        return this;
    }

    boolean always(Route route) { return always.contains(route.method() + " " + route.pattern()); }
    private final Set<String> always = new HashSet<>();

    public Router add(String method, String pattern, Kind kind, RateLimiter.Limit limit, boolean session, java.time.Duration budget, Handler handler) {
        return add(method, pattern, kind, limit, session, budget, false, handler);
    }

    public Router add(String method, String pattern, Kind kind, RateLimiter.Limit limit, boolean session, java.time.Duration budget, boolean change,
                      Handler handler) {
        if (!METHODS.contains(method)) throw new IllegalArgumentException("Method " + method);
        if (!pattern.startsWith("/")) throw new IllegalArgumentException("Pattern must start with /");
        List<String> segments = segments(pattern);
        for (String s : segments)
            if (s.startsWith("{") && !validators.containsKey(s.substring(1, s.length() - 1)))
                throw new IllegalArgumentException("No validator for " + s);
        routes.add(new Route(method, pattern, Objects.requireNonNull(kind), Objects.requireNonNull(limit), handler, segments, session, budget, change, change));
        // Literal segments win over parameters.
        routes.sort(Comparator.comparingInt(Route::literals).reversed());
        return this;
    }

    public Result match(String method, String path) {
        List<String> parts = segments(path);
        Set<String> allowed = new TreeSet<>();
        for (Route route : routes) {
            Map<String, String> params = bind(route.segments(), parts);
            if (params == null) continue;
            if (route.method().equals(method)) return new Match(route, params);
            allowed.add(route.method());
        }
        return allowed.isEmpty() ? new NotFound() : new MethodNotAllowed(String.join(", ", allowed));
    }

    private Map<String, String> bind(List<String> pattern, List<String> parts) {
        if (pattern.size() != parts.size()) return null;
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < pattern.size(); i++) {
            String p = pattern.get(i), value = parts.get(i);
            if (p.startsWith("{")) {
                String name = p.substring(1, p.length() - 1);
                if (value.isEmpty() || !validators.get(name).test(value)) return null;
                params.put(name, value);
            } else if (!p.equals(value)) return null;
        }
        return params;
    }

    private static List<String> segments(String path) {
        if (path.equals("/")) return List.of();
        return List.of(path.substring(1).split("/", -1));
    }
}
