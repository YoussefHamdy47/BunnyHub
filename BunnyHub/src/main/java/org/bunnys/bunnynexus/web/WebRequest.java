package org.bunnys.bunnynexus.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A request that passed every pipeline check (host, shape, rate limit, route). Handlers read only this and never the
 * JDK exchange, so they are tested by building one directly.
 *
 * @param path      the matched path (normalised: no trailing slash, no dot segments)
 * @param params    path parameters, already validated by the {@link Router}
 * @param query     decoded query parameters; unknown ones are simply never read
 * @param headers   lower-case header names to their first value
 * @param form      decoded POST fields (empty for GET and HEAD)
 * @param clientKey the rate-limit key of the client (never stored)
 * @param requestId the id sent back as {@code X-Request-Id} and printed on error pages
 */
public record WebRequest(String method, String path, Map<String, String> params, Map<String, List<String>> query,
                         Map<String, String> headers, Map<String, String> form, String clientKey, String requestId,
                         Instant receivedAt) {
    public WebRequest {
        params = Map.copyOf(params); query = Map.copyOf(query); headers = Map.copyOf(headers); form = Map.copyOf(form);
    }

    /** A GET for {@code path} with these path parameters, for tests. */
    public static WebRequest get(String path, Map<String, String> params, Map<String, List<String>> query) {
        return new WebRequest("GET", path, params, query, Map.of(), Map.of(), "test", "test-request", Instant.EPOCH);
    }

    public Optional<String> param(String name) { return Optional.ofNullable(params.get(name)); }

    /** The first value of a query parameter. */
    public Optional<String> query(String name) {
        List<String> values = query.get(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    public Optional<String> header(String lowerCaseName) { return Optional.ofNullable(headers.get(lowerCaseName)); }
}
