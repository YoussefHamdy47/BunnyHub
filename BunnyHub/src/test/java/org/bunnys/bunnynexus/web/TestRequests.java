package org.bunnys.bunnynexus.web;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Raw requests for pipeline tests: no sockets. */
final class TestRequests {
    private TestRequests() {}

    static final String HOST = "bunnynexus.example.com";
    static final WebConfig CONFIG = new WebConfig(true, 8080, URI.create("https://" + HOST), false, false);

    static RawRequest get(String target, String... headerPairs) { return request("GET", target, new byte[0], headerPairs); }

    static RawRequest request(String method, String target, byte[] body, String... headerPairs) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("Host", List.of(HOST));
        for (int i = 0; i < headerPairs.length; i += 2)
            headers.computeIfAbsent(headerPairs[i], k -> new ArrayList<>()).add(headerPairs[i + 1]);
        return new RawRequest(method, target, headers, new ByteArrayInputStream(body), InetAddress.getLoopbackAddress());
    }

    static RawRequest withHost(String host, String target) {
        return new RawRequest("GET", target, Map.of("Host", List.of(host)), new ByteArrayInputStream(new byte[0]), InetAddress.getLoopbackAddress());
    }

    static RawRequest post(String target, String contentType, String body) {
        return request("POST", target, body.getBytes(StandardCharsets.UTF_8), "Content-Type", contentType);
    }
}
