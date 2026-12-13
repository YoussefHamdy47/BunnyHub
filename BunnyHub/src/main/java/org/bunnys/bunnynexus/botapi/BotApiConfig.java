package org.bunnys.bunnynexus.botapi;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.*;
import java.util.function.Function;

/**
 * The Bot API's settings (docs/WEBSITE_DESIGN.md section 11.2), read once at startup. Off unless
 * {@code BOT_API_ENABLED=true}; once on, a bad value is an error that names the key, never its value.
 *
 * @param enabled      {@code BOT_API_ENABLED=true}; anything else and nothing starts
 * @param port         {@code BOT_API_PORT}, 8081 by default
 * @param railway      running on Railway ({@code RAILWAY_PRIVATE_DOMAIN} is set): bind {@code ::}; otherwise {@code 127.0.0.1}
 * @param keys         {@code BOT_API_KEYS}: key ID (1 or 2) to key bytes, each at least 32 bytes
 * @param writes       {@code BOT_API_WRITES}: changes allowed unless it is {@code false} (the kill switch)
 * @param clientSecret {@code DISCORD_CLIENT_SECRET}, needed by {@code /auth/exchange} (phase 3)
 * @param dashboardUrl {@code DASHBOARD_URL}, to check {@code redirectUri} (phase 3)
 * @param accessLog    {@code BOT_API_ACCESS_LOG=true}: one line per request (section 9.5)
 */
public record BotApiConfig(boolean enabled, int port, boolean railway, Map<Integer, byte[]> keys, boolean writes,
                           Optional<String> clientSecret, Optional<URI> dashboardUrl, boolean accessLog) {
    public static final int DEFAULT_PORT = 8081;
    /** Section 9.2: a key that decodes to fewer bytes is refused. */
    public static final int MIN_KEY_BYTES = 32;
    /** Section 5.2: key IDs for rotation. */
    static final Set<Integer> KEY_IDS = Set.of(1, 2);

    public static final BotApiConfig OFF = new BotApiConfig(false, DEFAULT_PORT, false, Map.of(), true, Optional.empty(), Optional.empty(), false);

    public BotApiConfig {
        Map<Integer, byte[]> copy = new TreeMap<>();
        keys.forEach((id, key) -> copy.put(id, key.clone()));
        keys = Collections.unmodifiableMap(copy);
    }

    public static BotApiConfig from(Function<String, String> env) {
        // Exactly "true" (no other case, no spaces): the API stays off on anything less certain.
        if (!"true".equals(env.apply("BOT_API_ENABLED"))) return OFF;
        int port = port(strip(env.apply("BOT_API_PORT")));
        Map<Integer, byte[]> keys = keys(strip(env.apply("BOT_API_KEYS")));
        boolean writes = !"false".equalsIgnoreCase(strip(env.apply("BOT_API_WRITES")));
        Optional<String> secret = Optional.ofNullable(strip(env.apply("DISCORD_CLIENT_SECRET")));
        Optional<URI> dashboard = Optional.ofNullable(strip(env.apply("DASHBOARD_URL"))).map(v -> origin("DASHBOARD_URL", v));
        return new BotApiConfig(true, port, strip(env.apply("RAILWAY_PRIVATE_DOMAIN")) != null, keys, writes, secret, dashboard,
                "true".equalsIgnoreCase(strip(env.apply("BOT_API_ACCESS_LOG"))));
    }

    /** Section 5.1: every address on Railway's private network, loopback only anywhere else. */
    public InetAddress bindAddress() {
        try {
            return InetAddress.getByName(railway ? "::" : "127.0.0.1");
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The key with this ID, a copy. */
    public Optional<byte[]> key(int id) { return Optional.ofNullable(keys.get(id)).map(byte[]::clone); }

    static int port(String value) {
        if (value == null) return DEFAULT_PORT;
        try {
            int port = Integer.parseInt(value);
            if (port >= 1 && port <= 65535) return port;
        } catch (NumberFormatException ignored) {}
        throw new IllegalStateException("BOT_API_PORT must be a number from 1 to 65535.");
    }

    /** {@code 1:<base64>,2:<base64>}. Errors name the key ID, never a key. */
    static Map<Integer, byte[]> keys(String value) {
        if (value == null) throw new IllegalStateException("BOT_API_KEYS is not set.");
        Map<Integer, byte[]> keys = new TreeMap<>();
        for (String part : value.split(",")) {
            String entry = part.strip();
            int colon = entry.indexOf(':');
            if (colon < 0) throw new IllegalStateException("BOT_API_KEYS must look like 1:<base64>,2:<base64>.");
            int id;
            try {
                id = Integer.parseInt(entry.substring(0, colon).strip());
            } catch (NumberFormatException e) {
                throw new IllegalStateException("BOT_API_KEYS key IDs must be 1 or 2.");
            }
            if (!KEY_IDS.contains(id)) throw new IllegalStateException("BOT_API_KEYS key IDs must be 1 or 2.");
            if (keys.containsKey(id)) throw new IllegalStateException("BOT_API_KEYS lists key " + id + " twice.");
            byte[] key = decode(entry.substring(colon + 1).strip())
                    .orElseThrow(() -> new IllegalStateException("BOT_API_KEYS key " + id + " is not valid base64."));
            if (key.length < MIN_KEY_BYTES)
                throw new IllegalStateException("BOT_API_KEYS key " + id + " is shorter than " + MIN_KEY_BYTES + " bytes.");
            keys.put(id, key);
        }
        return keys;
    }

    /** Standard base64 (what the section 9.2 command prints), or base64url. */
    private static Optional<byte[]> decode(String text) {
        if (text.isEmpty()) return Optional.empty();
        try {
            return Optional.of(Base64.getDecoder().decode(text));
        } catch (IllegalArgumentException notStandard) {
            try {
                return Optional.of(Base64.getUrlDecoder().decode(text));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
    }

    /** Section 11.2: https unless the host is localhost or 127.0.0.1, an origin only (no path, query or trailing slash). */
    static URI origin(String key, String value) {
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

    private static String strip(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Names only, never values (section 9.2). */
    @Override public String toString() {
        return "BotApiConfig[BOT_API_ENABLED, BOT_API_PORT, BOT_API_KEYS, BOT_API_WRITES, DISCORD_CLIENT_SECRET, DASHBOARD_URL, BOT_API_ACCESS_LOG]";
    }
}
