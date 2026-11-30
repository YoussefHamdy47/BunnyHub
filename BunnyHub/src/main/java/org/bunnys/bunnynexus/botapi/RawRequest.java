package org.bunnys.bunnynexus.botapi;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A request exactly as the socket delivered it, before any check. {@link ApiServer} builds it from the JDK exchange;
 * tests build it directly, so the whole pipeline runs without opening a socket.
 *
 * @param target  the request target as sent ({@code /internal/v1/public/free?store=epic}); signed exactly as is
 * @param headers every header, any name case
 */
public record RawRequest(String method, String target, Map<String, List<String>> headers, InputStream body) {
    public RawRequest {
        Objects.requireNonNull(method); Objects.requireNonNull(target); Objects.requireNonNull(headers); Objects.requireNonNull(body);
    }

    /** A bodyless request, for tests. */
    public static RawRequest of(String method, String target, Map<String, List<String>> headers) {
        return new RawRequest(method, target, headers, new ByteArrayInputStream(new byte[0]));
    }
}
