package org.bunnys.bunnynexus.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.function.Function;

/**
 * The website's settings (docs/WEBSITE_DESIGN.md section 3.4), read once at startup. Phase 1 reads only the public
 * host's keys; {@code DASHBOARD_URL} and the secrets arrive with phase 2.
 *
 * @param enabled         {@code WEB_ENABLED=true}; anything else and nothing starts
 * @param port            {@code PORT} (Railway sets it), 8080 by default
 * @param publicUrl       {@code PUBLIC_URL}: https (http only for localhost and 127.0.0.1), no path, no trailing slash
 * @param accessLog       {@code WEB_ACCESS_LOG=true}: one line per request
 * @param trustCloudflare {@code WEB_TRUST_CLOUDFLARE=true}: client IPs from {@code CF-Connecting-IP} behind Cloudflare
 */
public record WebConfig(boolean enabled, int port, URI publicUrl, boolean accessLog, boolean trustCloudflare) {
    public static final int DEFAULT_PORT = 8080;
    public static final WebConfig OFF = new WebConfig(false, DEFAULT_PORT, null, false, false);

    /**
     * Reads the settings. Off unless {@code WEB_ENABLED} is exactly {@code true}; once on, a bad value is an error
     * that names the key (never its value), so the service logs why it refused to start.
     */
    public static WebConfig from(Function<String, String> env) {
        if (!"true".equalsIgnoreCase(strip(env.apply("WEB_ENABLED")))) return OFF;
        int port = port(strip(env.apply("PORT")));
        URI publicUrl = siteUrl("PUBLIC_URL", strip(env.apply("PUBLIC_URL")));
        return new WebConfig(true, port, publicUrl, "true".equalsIgnoreCase(strip(env.apply("WEB_ACCESS_LOG"))),
                "true".equalsIgnoreCase(strip(env.apply("WEB_TRUST_CLOUDFLARE"))));
    }

    static int port(String value) {
        if (value == null) return DEFAULT_PORT;
        try {
            int port = Integer.parseInt(value);
            if (port >= 1 && port <= 65535) return port;
        } catch (NumberFormatException ignored) {}
        throw new IllegalStateException("PORT must be a number from 1 to 65535.");
    }

    /** Section 3.4: https unless the host is localhost or 127.0.0.1, an origin only (no path, query or trailing slash). */
    static URI siteUrl(String key, String value) {
        if (value == null) throw new IllegalStateException(key + " is not set.");
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(key + " is not a valid URL.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        if (host.isEmpty()) throw new IllegalStateException(key + " needs a host name.");
        if (!scheme.equals("https") && !(scheme.equals("http") && local))
            throw new IllegalStateException(key + " must use https (http only for localhost or 127.0.0.1).");
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (uri.getRawPath() != null && !uri.getRawPath().isEmpty()))
            throw new IllegalStateException(key + " must be an origin only, with no path and no trailing slash.");
        return URI.create(scheme + "://" + host + (uri.getPort() == -1 ? "" : ":" + uri.getPort()));
    }

    /** The port a browser uses for {@link #publicUrl}: the explicit one, else the scheme's default. */
    public int publicPort() {
        return publicUrl.getPort() != -1 ? publicUrl.getPort() : publicUrl.getScheme().equals("https") ? 443 : 80;
    }

    /** An absolute link on the public host. {@code path} is our own and starts with {@code /}. */
    public String link(String path) { return publicUrl + path; }

    private static String strip(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Names only, never values (section 3.4). */
    @Override public String toString() {
        return "WebConfig[WEB_ENABLED, PORT, PUBLIC_URL, WEB_ACCESS_LOG, WEB_TRUST_CLOUDFLARE]";
    }
}
