package org.bunnys.bunnynexus.botapi;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bunnys.utils.BunnyLog;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The only class that knows about sockets: the JDK's {@code HttpServer} on virtual threads, feeding every exchange to
 * the {@link Pipeline} and writing back what it returns.
 */
public final class ApiServer {
    /**
     * The JDK server's own limits (section 5.1), as system properties read once when the server class first loads.
     * All seven exist in JDK 21 ({@code sun.net.httpserver.ServerConfig}); times are seconds. A value already given with
     * {@code -D} is kept.
     */
    static final Map<String, String> JDK_LIMITS = jdkLimits();

    private static Map<String, String> jdkLimits() {
        Map<String, String> limits = new LinkedHashMap<>();
        limits.put("sun.net.httpserver.maxReqTime", "10");
        limits.put("sun.net.httpserver.maxRspTime", "30");
        limits.put("sun.net.httpserver.idleInterval", "30");
        limits.put("sun.net.httpserver.maxIdleConnections", "32");
        limits.put("sun.net.httpserver.maxReqHeaders", String.valueOf(Pipeline.MAX_HEADERS));
        limits.put("sun.net.httpserver.maxReqHeaderSize", String.valueOf(Pipeline.MAX_HEADER_BYTES));
        limits.put("jdk.httpserver.maxConnections", "256");
        return Collections.unmodifiableMap(limits);
    }

    /** Section 5.1: the listen backlog. */
    static final int BACKLOG = 64;
    /** Stack per exchange thread: they only parse, wait for the handler and write. */
    static final long STACK_BYTES = 256 * 1024;

    private final HttpServer server;
    private final ExecutorService executor;

    private ApiServer(HttpServer server, ExecutorService executor) { this.server = server; this.executor = executor; }

    /** Binds {@code address:port} and starts serving. Throws when the port is taken; the caller logs and skips the API. */
    public static ApiServer start(InetAddress address, int port, Pipeline pipeline) throws IOException {
        applyJdkLimits();
        HttpServer server = HttpServer.create(new InetSocketAddress(address, port), BACKLOG);
        // Platform threads, not virtual: on JDK 21 a socket write blocked inside the JDK server's synchronized code pins a
        // virtual thread's carrier, so a few clients that never read could stall every virtual thread in the bot. One
        // thread per open exchange, so at most jdk.httpserver.maxConnections (256); the handlers stay virtual.
        ExecutorService executor = Executors.newThreadPerTaskExecutor(Thread.ofPlatform().name("BotApi-", 0).daemon().stackSize(STACK_BYTES).factory());
        server.setExecutor(executor);
        server.createContext("/", exchange -> serve(exchange, pipeline));
        server.start();
        return new ApiServer(server, executor);
    }

    /** Sets the limits not already set, and logs the values in effect. */
    static String applyJdkLimits() {
        StringJoiner effective = new StringJoiner(", ");
        JDK_LIMITS.forEach((name, value) -> {
            if (System.getProperty(name) == null) System.setProperty(name, value);
            effective.add(name.substring(name.lastIndexOf('.') + 1) + "=" + System.getProperty(name));
        });
        String line = effective.toString();
        BunnyLog.report("[BotApi] JDK server limits: " + line);
        return line;
    }

    public InetSocketAddress address() { return server.getAddress(); }

    public void stop() {
        server.stop(1);
        executor.shutdownNow();
    }

    private static void serve(HttpExchange exchange, Pipeline pipeline) {
        try (exchange) {
            Map<String, List<String>> headers = new HashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k, List.copyOf(v)));
            var raw = new RawRequest(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers, exchange.getRequestBody());
            pipeline.handle(raw, response -> write(exchange, response));
        } catch (RuntimeException ignored) {
            // The pipeline already turned failures into responses; this is a client that went away mid-write.
        }
    }

    private static void write(HttpExchange exchange, ApiResponse response) {
        try {
            var out = exchange.getResponseHeaders();
            for (var h : response.headers()) out.add(h.getKey(), h.getValue());
            byte[] body = response.bodyUnsafe();
            int status = response.status();
            if (status == 304 || status == 204 || body.length == 0) {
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
