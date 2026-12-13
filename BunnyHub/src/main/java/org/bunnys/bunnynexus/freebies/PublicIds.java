package org.bunnys.bunnynexus.freebies;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

/**
 * A free game's public page ID (contract v6): ten lowercase base32 characters from the SHA-256 of the offer ID. Given
 * once and never changed, even if the offer's ID or name changes later. On a clash with another offer's ID the next
 * candidate ({@code offerId#1}, {@code #2}, ...) is used.
 */
public final class PublicIds {
    private PublicIds() {}

    public static final Pattern FORMAT = Pattern.compile("[a-z2-7]{10}");
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz234567";

    /** Candidate {@code attempt} (0 first) for an offer. */
    public static String candidate(String offerId, int attempt) {
        String input = attempt == 0 ? offerId : offerId + "#" + attempt;
        byte[] hash;
        try {
            hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        StringBuilder out = new StringBuilder(10);
        int buffer = 0, bits = 0, i = 0;
        while (out.length() < 10) {
            buffer = (buffer << 8) | (hash[i++] & 0xFF);
            bits += 8;
            while (bits >= 5 && out.length() < 10) {
                out.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        return out.toString();
    }
}
