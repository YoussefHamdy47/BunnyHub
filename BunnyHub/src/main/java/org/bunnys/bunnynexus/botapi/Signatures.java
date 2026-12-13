package org.bunnys.bunnynexus.botapi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Request signing (docs/WEBSITE_DESIGN.md section 5.2). Every request carries {@code X-Bunny-Key}, {@code X-Bunny-Time},
 * {@code X-Bunny-Nonce}, {@code X-Bunny-Signature} and, when there is one, {@code X-Bunny-Session}. The signature is
 * base64url of {@code HMAC-SHA256(key, canonical)}, where {@code canonical} is these lines joined by {@code \n}: the
 * time, the nonce, the method, the request target exactly as sent, the hex SHA-256 of the body, and the hex SHA-256 of
 * the session token (an empty line when there is none).
 *
 * <p>Checked in this order: headers present once each, a known key ID, the time within 30 s, the nonce's shape, the
 * signature (constant time), then the nonce unseen in the last 60 s. The nonce is remembered only once the signature
 * verifies, so a flood of unsigned requests cannot fill the set.
 */
public final class Signatures {
    public static final String KEY = "x-bunny-key", TIME = "x-bunny-time", NONCE = "x-bunny-nonce", SESSION = "x-bunny-session",
            SIGNATURE = "x-bunny-signature";
    public static final Duration MAX_SKEW = Duration.ofSeconds(30);
    public static final Duration NONCE_KEPT = Duration.ofSeconds(60);
    public static final int MAX_NONCES = 50_000;

    /** 16 random bytes, base64url without padding. */
    private static final Pattern NONCE_SHAPE = Pattern.compile("[A-Za-z0-9_-]{22}");
    private static final Pattern TIME_SHAPE = Pattern.compile("[0-9]{1,12}");
    /** 32 bytes of HMAC-SHA256, base64url with or without padding. */
    private static final Pattern SIGNATURE_SHAPE = Pattern.compile("[A-Za-z0-9_-]{43}=?");

    /** Why a request was refused; logged, never sent. */
    public enum Failure {
        MISSING_HEADER, REPEATED_HEADER, UNKNOWN_KEY, BAD_TIME, OUTSIDE_WINDOW, BEFORE_START, BAD_NONCE, BAD_SIGNATURE, REPLAYED_NONCE,
        NONCE_SET_FULL,
        /** A write whose nonce is already in {@code ApiNonces} (section 5.2, rule 7). */
        REPLAYED_WRITE
    }

    /** @param session the visitor's session token when the request carried one; @param nonce the request's nonce */
    public sealed interface Result permits Verified, Refused {}
    public record Verified(int keyId, Optional<String> session, String nonce) implements Result {}
    public record Refused(Failure failure) implements Result {}

    private final Map<Integer, byte[]> keys;
    private final Clock clock;
    private final long startedSecond;
    private final Cache<String, Boolean> nonces;

    /** Signatures for an API starting now: requests signed at or before this second are refused (section 5.2). */
    public Signatures(Map<Integer, byte[]> keys, Clock clock) { this(keys, clock, clock.instant()); }

    /**
     * @param started when the API started. The nonce set lives in memory and is empty after a restart, so a request
     *                signed at or before this second could be a replay of one the previous process already served.
     */
    public Signatures(Map<Integer, byte[]> keys, Clock clock, java.time.Instant started) {
        Map<Integer, byte[]> copy = new HashMap<>();
        keys.forEach((id, key) -> copy.put(id, key.clone()));
        this.keys = Map.copyOf(copy);
        this.clock = clock;
        this.startedSecond = started.getEpochSecond();
        this.nonces = Caffeine.newBuilder().expireAfterWrite(NONCE_KEPT).ticker(this::nanos).executor(Runnable::run).build();
    }

    private long nanos() {
        var now = clock.instant();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }

    /** {@link #authenticate} then {@link #remember}: the whole section 5.2 check, for callers with no limit in between. */
    public Result verify(String method, String target, byte[] body, Function<String, List<String>> headers) {
        Result result = authenticate(method, target, body, headers);
        return result instanceof Verified v ? remember(v) : result;
    }

    /**
     * Every check but the nonce's reuse; nothing is stored. The pipeline applies the global {@code signed} bucket
     * (section 10.2) between this and {@link #remember}, so even a valid key cannot fill the nonce set.
     *
     * @param headers lower-case header name to every value it was sent with
     */
    public Result authenticate(String method, String target, byte[] body, Function<String, List<String>> headers) {
        List<String> key = headers.apply(KEY), time = headers.apply(TIME), nonce = headers.apply(NONCE), signature = headers.apply(SIGNATURE),
                session = headers.apply(SESSION);
        if (key.isEmpty() || time.isEmpty() || nonce.isEmpty() || signature.isEmpty()) return new Refused(Failure.MISSING_HEADER);
        if (key.size() > 1 || time.size() > 1 || nonce.size() > 1 || signature.size() > 1 || session.size() > 1)
            return new Refused(Failure.REPEATED_HEADER);

        String keyText = key.getFirst().strip();
        byte[] secret = keyText.matches("[0-9]") ? keys.get(Integer.parseInt(keyText)) : null;
        if (secret == null) return new Refused(Failure.UNKNOWN_KEY);

        String timeText = time.getFirst().strip();
        if (!TIME_SHAPE.matcher(timeText).matches()) return new Refused(Failure.BAD_TIME);
        long sent = Long.parseLong(timeText);
        if (Math.abs(clock.instant().getEpochSecond() - sent) > MAX_SKEW.toSeconds()) return new Refused(Failure.OUTSIDE_WINDOW);
        if (sent <= startedSecond) return new Refused(Failure.BEFORE_START);

        String nonceText = nonce.getFirst().strip();
        if (!NONCE_SHAPE.matcher(nonceText).matches()) return new Refused(Failure.BAD_NONCE);

        String signatureText = signature.getFirst().strip();
        if (!SIGNATURE_SHAPE.matcher(signatureText).matches()) return new Refused(Failure.BAD_SIGNATURE);
        byte[] given;
        try {
            given = Base64.getUrlDecoder().decode(signatureText);
        } catch (IllegalArgumentException e) {
            return new Refused(Failure.BAD_SIGNATURE);
        }
        Optional<String> token = session.isEmpty() || session.getFirst().isEmpty() ? Optional.empty() : Optional.of(session.getFirst());
        byte[] expected = hmac(secret, canonical(sent, nonceText, method, target, body, token.orElse(null)));
        if (!MessageDigest.isEqual(expected, given)) return new Refused(Failure.BAD_SIGNATURE);
        return new Verified(Integer.parseInt(keyText), token, nonceText);
    }

    /** Stores a verified request's nonce: refused when it was seen in the last 60 s, or (last resort) when the set is full. */
    public Result remember(Verified verified) {
        if (nonces.estimatedSize() >= MAX_NONCES) {
            nonces.cleanUp();
            if (nonces.estimatedSize() >= MAX_NONCES) return new Refused(Failure.NONCE_SET_FULL);
        }
        if (nonces.asMap().putIfAbsent(verified.nonce(), Boolean.TRUE) != null) return new Refused(Failure.REPLAYED_NONCE);
        return verified;
    }

    /** Nonces held right now, for tests. */
    long nonces() {
        nonces.cleanUp();
        return nonces.estimatedSize();
    }

    // ---- the signing rule, shared with the website (contract/signing-vector.json) ----

    /** @param session the session token, or null when the request has none */
    public static String canonical(long time, String nonce, String method, String target, byte[] body, String session) {
        return time + "\n" + nonce + "\n" + method + "\n" + target + "\n" + sha256Hex(body) + "\n"
                + (session == null ? "" : sha256Hex(session.getBytes(StandardCharsets.UTF_8)));
    }

    /** base64url, no padding, of HMAC-SHA256(key, canonical). */
    public static String sign(byte[] key, String canonical) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, canonical));
    }

    static byte[] hmac(byte[] key, String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
        }
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
