package org.bunnys.bunnynexus.web;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A request exactly as the socket delivered it, before any check. {@link WebServer} builds it from the JDK exchange;
 * tests build it directly, so the whole pipeline runs without opening a socket.
 *
 * @param target  the request target as sent ({@code /free-games?ref=discord})
 * @param headers every header, any name case
 * @param remote  the connecting address (Railway's edge in production)
 */
public record RawRequest(String method, String target, Map<String, List<String>> headers, InputStream body, InetAddress remote) {
    public RawRequest {
        Objects.requireNonNull(method); Objects.requireNonNull(target); Objects.requireNonNull(headers);
        Objects.requireNonNull(body); Objects.requireNonNull(remote);
    }

    /** A bodyless request, for tests. */
    public static RawRequest of(String method, String target, Map<String, List<String>> headers) {
        return new RawRequest(method, target, headers, new ByteArrayInputStream(new byte[0]), InetAddress.getLoopbackAddress());
    }
}
