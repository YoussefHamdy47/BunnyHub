package org.bunnys.bunnynexus.web;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.function.Supplier;

/**
 * Public pages and API answers rendered once per data version (section 4.4): the bytes, their gzip form and a strong
 * ETag per {@code (route, variant, version)}, at most 64 entries. A new {@link SiteData#version()} means a new key,
 * so the next visitor re-renders and the old entry ages out. Only 200s are kept.
 */
public final class PageCache {
    public static final int MAX_ENTRIES = 64;

    /** @param variant the store, limit or other query value that changes the page ("" for none) */
    public record Key(String route, String variant, long version) {}

    private final Cache<Key, WebResponse> entries = Caffeine.newBuilder().maximumSize(MAX_ENTRIES).executor(Runnable::run).build();

    /** The cached response, or a fresh render (one at a time per key) that is cached when it is a 200. */
    public WebResponse get(Key key, Supplier<WebResponse> render) {
        WebResponse cached = entries.getIfPresent(key);
        if (cached != null) return cached;
        WebResponse fresh = prepare(render.get());
        if (fresh.status() == 200) entries.put(key, fresh);
        return fresh;
    }

    long size() {
        entries.cleanUp();
        return entries.estimatedSize();
    }

    /**
     * Adds the strong ETag (the first 16 bytes of the body's SHA-256, base64url) and, for compressible bodies of at
     * least 1 KB that may be compressed, the gzip bytes. Never for {@code no-store} responses (dashboard, BREACH).
     */
    static WebResponse prepare(WebResponse r) {
        if (r.caching() == WebResponse.Caching.NO_STORE || r.status() != 200) return r;
        byte[] body = r.bodyUnsafe();
        String etag = "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(sha256(body), 16)) + "\"";
        String type = r.contentType() == null ? "" : r.contentType();
        boolean text = type.startsWith("text/") || type.startsWith("application/json") || type.startsWith("application/xml")
                || type.startsWith("application/javascript");
        byte[] gzip = text && body.length >= Pipeline.GZIP_MIN ? Pipeline.gzip(body) : null;
        return r.prepared(etag, gzip);
    }

    private static byte[] sha256(byte[] body) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(body);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
