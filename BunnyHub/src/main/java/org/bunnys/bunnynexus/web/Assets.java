package org.bunnys.bunnynexus.web;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * The site's static files (section 4.4), read from {@code src/main/resources/web/} once at startup into memory and
 * served at fingerprinted paths ({@code /assets/site.3f9a1c.css}) that browsers may cache for a year. Nothing is read
 * from disk per request, and only these exact names exist.
 */
public final class Assets {
    /** File name, content type. */
    private static final Map<String, String> FILES = Map.of(
            "site.css", "text/css; charset=utf-8",
            "site.js", "application/javascript; charset=utf-8",
            "og.png", "image/png");

    private final Map<String, WebResponse> byPath;
    private final Map<String, String> paths;
    private final WebResponse favicon;

    private Assets(Map<String, WebResponse> byPath, Map<String, String> paths, WebResponse favicon) {
        this.byPath = Map.copyOf(byPath);
        this.paths = Map.copyOf(paths);
        this.favicon = favicon;
    }

    public static Assets load() throws IOException {
        Map<String, WebResponse> byPath = new HashMap<>();
        Map<String, String> paths = new HashMap<>();
        for (var e : FILES.entrySet()) {
            byte[] bytes = read(e.getKey());
            String name = fingerprinted(e.getKey(), bytes);
            byPath.put(name, PageCache.prepare(WebResponse.of(200, e.getValue(), bytes).caching(WebResponse.Caching.IMMUTABLE)));
            paths.put(e.getKey(), "/assets/" + name);
        }
        // Browsers ask for /favicon.ico by name, so it cannot be fingerprinted: cached like a page.
        WebResponse favicon = PageCache.prepare(WebResponse.of(200, "image/x-icon", read("favicon.ico"))
                .caching(WebResponse.Caching.PUBLIC));
        return new Assets(byPath, paths, favicon);
    }

    private static byte[] read(String name) throws IOException {
        try (InputStream in = Assets.class.getResourceAsStream("/web/" + name)) {
            if (in == null) throw new IOException("web/" + name + " is missing from the jar");
            return in.readAllBytes();
        }
    }

    /** {@code site.css} → {@code site.3f9a1c.css}: the first 6 hex digits of the file's SHA-256. */
    static String fingerprinted(String name, byte[] bytes) {
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 6);
            int dot = name.lastIndexOf('.');
            return name.substring(0, dot) + "." + hash + name.substring(dot);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The served path of a source file ({@code site.css} → {@code /assets/site.3f9a1c.css}). */
    public String path(String file) {
        String path = paths.get(file);
        if (path == null) throw new IllegalArgumentException("Unknown asset " + file);
        return path;
    }

    /** Validator for the router's {@code {asset}} parameter. */
    public boolean exists(String fingerprintedName) { return byPath.containsKey(fingerprintedName); }

    public WebResponse serve(String fingerprintedName) { return byPath.get(fingerprintedName); }

    public WebResponse favicon() { return favicon; }
}
