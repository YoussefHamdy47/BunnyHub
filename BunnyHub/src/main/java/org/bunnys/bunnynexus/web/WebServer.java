package org.bunnys.bunnynexus.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bunnys.utils.BunnyLog;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The only class that knows about sockets: the JDK's {@code HttpServer} on virtual threads, feeding every exchange to
 * the {@link Pipeline} and writing back what it returns. Swapping to another server later touches only this class.
 */
public final class WebServer {
    /**
     * The JDK server's own limits (section 4.1), as system properties read once when the server class first loads.
     * All six were checked to exist in JDK 21 ({@code sun.net.httpserver.ServerConfig}, 21.0.13): times are seconds.
     * A value already given with {@code -D} is kept.
     */
    static final Map<String, String> JDK_LIMITS = jdkLimits();

    private static Map<String, String> jdkLimits() {
        Map<String, String> limits = new LinkedHashMap<>();
        limits.put("sun.net.httpserver.maxReqTime", "10");
        limits.put("sun.net.httpserver.maxRspTime", "30");
        limits.put("sun.net.httpserver.idleInterval", "30");
        limits.put("sun.net.httpserver.maxIdleConnections", "32");
        limits.put("sun.net.httpserver.maxReqHeaders", "64");
        limits.put("jdk.httpserver.maxConnections", "256");
        return Collections.unmodifiableMap(limits);
    }

    /** Section 4.1: the listen backlog. */
    static final int BACKLOG = 64;

    private final HttpServer server;
    private final ExecutorService executor;

    private WebServer(HttpServer server, ExecutorService executor) { this.server = server; this.executor = executor; }

    /** Binds {@code 0.0.0.0:port} and starts serving. Throws when the port is taken; the caller logs and skips the site. */
    public static WebServer start(int port, Pipeline pipeline) throws IOException {
        applyJdkLimits();
        HttpServer server = HttpServer.create(new InetSocketAddress(port), BACKLOG);
        ExecutorService executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("BunnyWeb-", 0).factory());
        server.setExecutor(executor);
        server.createContext("/", exchange -> serve(exchange, pipeline));
        server.start();
        return new WebServer(server, executor);
    }

    /** Sets the limits not already set, and logs the values in effect. */
    static String applyJdkLimits() {
        StringJoiner effective = new StringJoiner(", ");
        JDK_LIMITS.forEach((name, value) -> {
            if (System.getProperty(name) == null) System.setProperty(name, value);
            effective.add(name.substring(name.lastIndexOf('.') + 1) + "=" + System.getProperty(name));
        });
        String line = effective.toString();
        BunnyLog.report("[Web] JDK server limits: " + line);
        return line;
    }

    public int port() { return server.getAddress().getPort(); }

    public void stop() {
        server.stop(1);
        executor.shutdownNow();
    }

    private static void serve(HttpExchange exchange, Pipeline pipeline) {
        try (exchange) {
            Map<String, List<String>> headers = new HashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k, List.copyOf(v)));
            var raw = new RawRequest(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers,
                    exchange.getRequestBody(), exchange.getRemoteAddress().getAddress());
            pipeline.handle(raw, response -> write(exchange, response));
        } catch (RuntimeException ignored) {
            // The pipeline already turned failures into responses; this is a client that went away mid-write.
        }
    }

    private static void write(HttpExchange exchange, WebResponse response) {
        try {
            var out = exchange.getResponseHeaders();
            for (var h : response.headers()) out.add(h.getKey(), h.getValue());
            byte[] body = response.bodyUnsafe();
            int status = response.status();
            boolean head = exchange.getRequestMethod().equals("HEAD");
            if (status == 304 || status == 204) {
                exchange.sendResponseHeaders(status, -1);
            } else if (head) {
                out.set("Content-Length", String.valueOf(body.length));
                exchange.sendResponseHeaders(status, -1);
            } else if (body.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.sendResponseHeaders(status, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            }
        } catch (IOException ignored) {
            // Client gone; nothing to do.
        }
    }
}
