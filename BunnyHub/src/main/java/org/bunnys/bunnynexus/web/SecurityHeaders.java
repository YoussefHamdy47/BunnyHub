package org.bunnys.bunnynexus.web;

import java.util.List;
import java.util.Map;

/** The headers every response gets (section 8.5), whatever its status. */
public final class SecurityHeaders {
    private SecurityHeaders() {}

    /**
     * Section 8.5: start HSTS at 300 seconds for the first week on the real domain, then raise this to 31536000
     * (one year). No includeSubDomains, no preload.
     */
    static final long HSTS_MAX_AGE = 300;

    static final List<Map.Entry<String, String>> COMMON = List.of(
            Map.entry("X-Content-Type-Options", "nosniff"),
            Map.entry("Referrer-Policy", "strict-origin-when-cross-origin"),
            Map.entry("X-Frame-Options", "DENY"),
            Map.entry("Cross-Origin-Opener-Policy", "same-origin"),
            Map.entry("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=(), usb=()"),
            Map.entry("Strict-Transport-Security", "max-age=" + HSTS_MAX_AGE));

    /** The public host, phases 1 and 2. */
    public static final String PUBLIC_CSP = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' https:; "
            + "frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    /** JSON from {@code /api/v1}. */
    public static final String API_CSP = "default-src 'none'; frame-ancestors 'none'";

    /** {@code api}: the response belongs to {@code /api/}; otherwise it gets the public page policy. */
    static void apply(List<Map.Entry<String, String>> headers, boolean api) {
        headers.addAll(COMMON);
        headers.add(Map.entry("Content-Security-Policy", api ? API_CSP : PUBLIC_CSP));
    }
}
