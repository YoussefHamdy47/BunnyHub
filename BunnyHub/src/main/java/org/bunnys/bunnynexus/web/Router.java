package org.bunnys.bunnynexus.web;

import java.util.*;
import java.util.function.Predicate;

/**
 * Matches a method and a normalised path against route patterns such as {@code /free-games/{store}} (section 4.3,
 * step 6). Matching is case-sensitive; every path parameter must pass its validator, so a handler never sees an
 * unknown store or a malformed id. HEAD is served by GET routes.
 */
public final class Router {
    /** Which rate-limit class and response style a route uses (section 9.2). */
    public enum RouteClass { PAGE, ASSET, API, HEALTH }

    @FunctionalInterface public interface Handler { WebResponse handle(WebRequest request) throws Exception; }

    public record Route(String method, String pattern, RouteClass routeClass, Handler handler, List<String> segments) {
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

    public Router get(String pattern, RouteClass routeClass, Handler handler) { return add("GET", pattern, routeClass, handler); }

    public Router add(String method, String pattern, RouteClass routeClass, Handler handler) {
        if (!pattern.startsWith("/")) throw new IllegalArgumentException("Pattern must start with /");
        List<String> segments = segments(pattern);
        for (String s : segments)
            if (s.startsWith("{") && !validators.containsKey(s.substring(1, s.length() - 1)))
                throw new IllegalArgumentException("No validator for " + s);
        routes.add(new Route(method, pattern, routeClass, handler, segments));
        // Literal segments win over parameters (/free-games/history before /free-games/{store}).
        routes.sort(Comparator.comparingInt(Route::literals).reversed());
        return this;
    }

    public Result match(String method, String path) {
        String lookup = method.equals("HEAD") ? "GET" : method;
        List<String> parts = segments(path);
        Set<String> allowed = new TreeSet<>();
        for (Route route : routes) {
            Map<String, String> params = bind(route.segments(), parts);
            if (params == null) continue;
            if (route.method().equals(lookup)) return new Match(route, params);
            allowed.add(route.method());
        }
        if (allowed.isEmpty()) return new NotFound();
        if (allowed.contains("GET")) allowed.add("HEAD");
        return new MethodNotAllowed(String.join(", ", allowed));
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
