package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.accounts.WebSessions;

import java.time.Instant;
import java.util.*;

/**
 * A request that passed every pipeline check (shape, signature, route, session, rate limit). Handlers read only this
 * and never the JDK exchange, so they are tested by building one directly.
 *
 * @param path      the matched path
 * @param params    path parameters, already validated by the {@link Router}
 * @param query     decoded query parameters
 * @param body      the JSON body (empty for GET and DELETE); read it with {@link Json#read}
 * @param session   the visitor's session token, when the website sent one
 * @param requestId the id sent back as {@code X-Request-Id}
 * @param user      the live session behind {@code session}, on routes that need one (section 7.2)
 */
public record ApiRequest(String method, String path, Map<String, String> params, Map<String, List<String>> query, byte[] body,
                         Optional<String> session, String requestId, Instant receivedAt, Optional<WebSessions.Session> user) {
    public ApiRequest {
        params = Map.copyOf(params); query = Map.copyOf(query); body = body.clone(); Objects.requireNonNull(session); Objects.requireNonNull(user);
    }

    public ApiRequest(String method, String path, Map<String, String> params, Map<String, List<String>> query, byte[] body,
                      Optional<String> session, String requestId, Instant receivedAt) {
        this(method, path, params, query, body, session, requestId, receivedAt, Optional.empty());
    }

    /** A GET for {@code path} with these query parameters, for tests. */
    public static ApiRequest get(String path, Map<String, List<String>> query) {
        return new ApiRequest("GET", path, Map.of(), query, new byte[0], Optional.empty(), "test-request", Instant.EPOCH);
    }

    public Optional<String> param(String name) { return Optional.ofNullable(params.get(name)); }

    /** The session user; only call on routes registered with a session (the pipeline guarantees one there). */
    public WebSessions.Session sessionUser() { return user.orElseThrow(() -> new IllegalStateException("No session on this route")); }

    /** The first value of a query parameter; empty when absent. */
    public Optional<String> query(String name) {
        List<String> values = query.get(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    /** The first query parameter that is not one of {@code allowed}, or is sent more than once (section 5.1: no silent typos). */
    public Optional<String> unexpectedQuery(Set<String> allowed) {
        for (var e : new TreeMap<>(query).entrySet())
            if (!allowed.contains(e.getKey()) || e.getValue().size() > 1) return Optional.of(e.getKey());
        return Optional.empty();
    }

    @Override public String toString() { return "ApiRequest[" + method + " " + path + " " + requestId + "]"; }
}
