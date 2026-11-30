package org.bunnys.bunnynexus.botapi;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;

/** Signed raw requests for pipeline tests: no sockets. */
final class TestRequests {
    private TestRequests() {}

    static final byte[] KEY_1 = bytes(1), KEY_2 = bytes(101);
    static final Map<Integer, byte[]> KEYS = Map.of(1, KEY_1);
    private static final SecureRandom RANDOM = new SecureRandom();

    static byte[] bytes(int start) {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) key[i] = (byte) (start + i);
        return key;
    }

    static String nonce() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** What to sign and send; tests change one part to prove the signature covers it. */
    static final class Builder {
        final Clock clock;
        String method = "GET", target = "/internal/v1/public/free";
        byte[] body = new byte[0];
        String session;
        int keyId = 1;
        byte[] key = KEY_1;
        long time;
        String nonce = TestRequests.nonce();
        final Map<String, List<String>> extra = new LinkedHashMap<>();

        Builder(Clock clock) { this.clock = clock; this.time = clock.instant().getEpochSecond(); }

        Builder method(String m) { method = m; return this; }
        Builder target(String t) { target = t; return this; }
        Builder body(String json) { body = json.getBytes(StandardCharsets.UTF_8); return this; }
        Builder session(String s) { session = s; return this; }
        Builder key(int id, byte[] k) { keyId = id; key = k; return this; }
        Builder time(long t) { time = t; return this; }
        Builder nonce(String n) { nonce = n; return this; }
        Builder header(String name, String value) { extra.computeIfAbsent(name, k -> new ArrayList<>()).add(value); return this; }

        String signature() { return Signatures.sign(key, Signatures.canonical(time, nonce, method, target, body, session)); }

        Map<String, List<String>> headers(String signature) {
            Map<String, List<String>> h = new LinkedHashMap<>();
            h.put("Host", List.of("127.0.0.1:8081"));
            h.put("X-Bunny-Key", List.of(String.valueOf(keyId)));
            h.put("X-Bunny-Time", List.of(String.valueOf(time)));
            h.put("X-Bunny-Nonce", List.of(nonce));
            if (session != null) h.put("X-Bunny-Session", List.of(session));
            h.put("X-Bunny-Signature", List.of(signature));
            if (body.length > 0) h.put("Content-Type", List.of("application/json"));
            extra.forEach((k, v) -> h.merge(k, v, (a, b) -> { List<String> all = new ArrayList<>(a); all.addAll(b); return all; }));
            return h;
        }

        /** Signed as built. */
        RawRequest build() { return raw(headers(signature())); }

        /** Signed, then {@code change} alters what is sent (not what was signed). */
        RawRequest tampered(java.util.function.Consumer<Builder> change) {
            String signature = signature();
            change.accept(this);
            return raw(headers(signature));
        }

        RawRequest raw(Map<String, List<String>> headers) {
            return new RawRequest(method, target, headers, new ByteArrayInputStream(body));
        }

        /** The headers a {@link Signatures#verify} call reads, lower-cased. */
        java.util.function.Function<String, List<String>> lookup(Map<String, List<String>> headers) {
            Map<String, List<String>> lower = new HashMap<>();
            headers.forEach((k, v) -> lower.merge(k.toLowerCase(Locale.ROOT), v, (a, b) -> { List<String> all = new ArrayList<>(a); all.addAll(b); return all; }));
            return name -> lower.getOrDefault(name, List.of());
        }
    }

    static Builder signed(Clock clock) { return new Builder(clock); }

    static RawRequest unsigned(String target) {
        return RawRequest.of("GET", target, Map.of("Host", List.of("127.0.0.1:8081")));
    }
}
