package org.bunnys.bunnynexus.botapi;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An immutable response built by a handler. The pipeline adds {@code X-Content-Type-Options}, {@code Cache-Control},
 * {@code X-Request-Id} and, for public reads, the {@code ETag} and 304 when it finishes the request.
 */
public final class ApiResponse {
    /** How a response may be cached (section 9.4). */
    public enum Caching {
        /** Public reads: the website may keep them, and revalidates with {@code If-None-Match} (section 6.3). */
        PUBLIC("no-cache"),
        /** Everything else. */
        NO_STORE("no-store");

        public final String header;
        Caching(String header) { this.header = header; }
    }

    public static final String JSON = "application/json; charset=utf-8";

    private final int status;
    private final String contentType;
    private final byte[] body;
    private final List<Map.Entry<String, String>> headers;
    private final Caching caching;

    private ApiResponse(int status, String contentType, byte[] body, List<Map.Entry<String, String>> headers, Caching caching) {
        if (status < 100 || status > 599) throw new IllegalArgumentException("status");
        this.status = status;
        this.contentType = contentType;
        this.body = Objects.requireNonNull(body);
        this.headers = List.copyOf(headers);
        this.caching = Objects.requireNonNull(caching);
    }

    public static ApiResponse json(int status, byte[] json) { return new ApiResponse(status, JSON, json.clone(), List.of(), Caching.NO_STORE); }

    /** A body-less response, such as the bare 401 (section 5.2). */
    public static ApiResponse empty(int status) { return new ApiResponse(status, null, new byte[0], List.of(), Caching.NO_STORE); }

    /** A copy with one more header. Names and values may not contain line breaks. */
    public ApiResponse header(String name, String value) {
        if (!name.matches("[A-Za-z0-9-]+") || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)
            throw new IllegalArgumentException("Unsafe header");
        List<Map.Entry<String, String>> copy = new ArrayList<>(headers);
        copy.add(Map.entry(name, value));
        return new ApiResponse(status, contentType, body, copy, caching);
    }

    public ApiResponse caching(Caching value) { return new ApiResponse(status, contentType, body, headers, value); }

    /** The finished response as the server sends it (used only by {@link Pipeline}). */
    ApiResponse finished(int newStatus, byte[] newBody, List<Map.Entry<String, String>> allHeaders) {
        return new ApiResponse(newStatus, contentType, newBody, allHeaders, caching);
    }

    public int status() { return status; }
    public String contentType() { return contentType; }
    public byte[] body() { return body.clone(); }
    byte[] bodyUnsafe() { return body; }
    public List<Map.Entry<String, String>> headers() { return headers; }
    public Caching caching() { return caching; }

    /** The first value of a header, any name case; null when absent. */
    public String headerValue(String name) {
        for (var h : headers) if (h.getKey().equalsIgnoreCase(name)) return h.getValue();
        return null;
    }

    public String bodyText() { return new String(body, StandardCharsets.UTF_8); }
}
