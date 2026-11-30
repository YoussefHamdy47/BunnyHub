package org.bunnys.bunnynexus.web;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An immutable response built by a handler. The pipeline adds the security headers, {@code X-Request-Id},
 * {@code Cache-Control}, ETag/304 and gzip when it finishes the request (section 4.3, step 10).
 */
public final class WebResponse {
    /** How a response may be cached and compressed (section 4.4). */
    public enum Caching {
        /** Public pages and the API: {@code public, max-age=60, stale-while-revalidate=300}; gzip when asked. */
        PUBLIC("public, max-age=60, stale-while-revalidate=300", true),
        /** Fingerprinted assets: cached for a year. */
        IMMUTABLE("public, max-age=31536000, immutable", true),
        /** Errors, redirects that count clicks, health, and (phase 2) everything on the dashboard: never gzip (BREACH). */
        NO_STORE("no-store", false);

        public final String header;
        public final boolean gzip;
        Caching(String header, boolean gzip) { this.header = header; this.gzip = gzip; }
    }

    public static final String HTML = "text/html; charset=utf-8", JSON = "application/json; charset=utf-8",
            TEXT = "text/plain; charset=utf-8", XML = "application/xml; charset=utf-8";

    private final int status;
    private final String contentType;
    private final byte[] body;
    private final List<Map.Entry<String, String>> headers;
    private final Caching caching;
    private final String etag;
    private final byte[] gzip;

    private WebResponse(int status, String contentType, byte[] body, List<Map.Entry<String, String>> headers, Caching caching,
                        String etag, byte[] gzip) {
        if (status < 100 || status > 599) throw new IllegalArgumentException("status");
        this.status = status;
        this.contentType = contentType;
        this.body = Objects.requireNonNull(body);
        this.headers = List.copyOf(headers);
        this.caching = Objects.requireNonNull(caching);
        this.etag = etag;
        this.gzip = gzip;
    }

    public static WebResponse of(int status, String contentType, byte[] body) {
        return new WebResponse(status, contentType, body.clone(), List.of(), Caching.PUBLIC, null, null);
    }

    public static WebResponse html(int status, String html) { return of(status, HTML, html.getBytes(StandardCharsets.UTF_8)); }
    public static WebResponse text(int status, String text) { return of(status, TEXT, text.getBytes(StandardCharsets.UTF_8)); }
    public static WebResponse json(int status, byte[] json) { return of(status, JSON, json); }

    /** A body-less response such as the 404 for an unknown host. */
    public static WebResponse empty(int status) {
        return new WebResponse(status, null, new byte[0], List.of(), Caching.NO_STORE, null, null);
    }

    /** A redirect to our own path or to a stored, validated URL; never to a value taken from the request. */
    public static WebResponse redirect(int status, String location) {
        return empty(status).header("Location", location);
    }

    /** A copy with one more header. Names and values may not contain line breaks. */
    public WebResponse header(String name, String value) {
        if (!name.matches("[A-Za-z0-9-]+") || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)
            throw new IllegalArgumentException("Unsafe header");
        List<Map.Entry<String, String>> copy = new ArrayList<>(headers);
        copy.add(Map.entry(name, value));
        return new WebResponse(status, contentType, body, copy, caching, etag, gzip);
    }

    public WebResponse caching(Caching value) { return new WebResponse(status, contentType, body, headers, value, etag, gzip); }

    /** The same response with its strong ETag and pre-compressed body ({@link PageCache}, static assets). */
    WebResponse prepared(String strongEtag, byte[] gzipBody) {
        return new WebResponse(status, contentType, body, headers, caching, strongEtag, gzipBody);
    }

    /** The finished response as the server sends it (used only by {@link Pipeline}). */
    WebResponse finished(int newStatus, byte[] newBody, List<Map.Entry<String, String>> allHeaders) {
        return new WebResponse(newStatus, contentType, newBody, allHeaders, caching, etag, gzip);
    }

    public int status() { return status; }
    public String contentType() { return contentType; }
    public byte[] body() { return body.clone(); }
    int bodyLength() { return body.length; }
    byte[] bodyUnsafe() { return body; }
    public List<Map.Entry<String, String>> headers() { return headers; }
    public Caching caching() { return caching; }
    public String etag() { return etag; }
    byte[] gzipBody() { return gzip; }

    /** The first value of a header, any name case; null when absent. */
    public String headerValue(String name) {
        for (var h : headers) if (h.getKey().equalsIgnoreCase(name)) return h.getValue();
        return null;
    }

    public String bodyText() { return new String(body, StandardCharsets.UTF_8); }
}
