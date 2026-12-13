package org.bunnys.bunnynexus.freebies;

import com.mongodb.*;
import com.mongodb.client.*;
import org.bson.Document;
import java.net.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Opt-in, test-owned three-node replica set. No URI/environment configuration or existing database access. */
public final class LocalReplicaSet implements AutoCloseable {
    final String name = "bunny_verify_" + UUID.randomUUID().toString().replace("-", "");
    final Path directory;
    final List<Integer> ports = new ArrayList<>();
    final List<Process> processes = new ArrayList<>();
    final List<MongoClient> direct = new ArrayList<>();
    public MongoClient client;
    /** The replica set's connection string, for tools run outside the JVM (mongosh). */
    public String uri;

    public LocalReplicaSet() throws Exception {
        String executable = System.getProperty("bunny.test.mongod");
        if (executable == null || !Files.isRegularFile(Path.of(executable)))
            throw new IllegalStateException("Explicit -Dbunny.test.mongod=<local mongod executable> required; no external Mongo URI accepted.");
        Path root = Path.of(".tools", "replica-tests").toAbsolutePath().normalize();
        Files.createDirectories(root);
        directory = Files.createTempDirectory(root, "run-");
        try {
            for (int i = 0; i < 3; i++) {
                int port;
                do { try (var socket = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); } }
                while (ports.contains(port));
                ports.add(port);
                Path data = Files.createDirectory(directory.resolve("node-" + i));
                var command = List.of(Path.of(executable).toAbsolutePath().toString(), "--bind_ip", "127.0.0.1",
                        "--port", Integer.toString(port), "--dbpath", data.toString(), "--replSet", name,
                        "--oplogSize", "64", "--wiredTigerCacheSizeGB", "0.25", "--setParameter", "enableTestCommands=1",
                        "--setParameter", "diagnosticDataCollectionEnabled=false", "--logpath", data.resolve("mongo.log").toString());
                processes.add(new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(data.resolve("console.log").toFile()).start());
                var connection = connect("mongodb://127.0.0.1:" + port + "/?directConnection=true", 2);
                direct.add(connection);
                long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                while (true) {
                    if (!processes.get(i).isAlive()) throw new IllegalStateException("Test mongod exited; inspect " + data);
                    try {
                        var options = connection.getDatabase("admin").runCommand(new Document("getCmdLineOpts", 1));
                        var parsed = options.get("parsed", Document.class);
                        if (!Path.of(parsed.get("storage", Document.class).getString("dbPath")).toAbsolutePath().normalize().equals(data)
                                || !name.equals(parsed.get("replication", Document.class).getString("replSet")))
                            throw new IllegalStateException("Refusing non-test server on reserved port.");
                        break;
                    } catch (MongoException unavailable) {
                        if (System.nanoTime() >= deadline) throw unavailable;
                        Thread.sleep(100);
                    }
                }
            }
            var members = new ArrayList<Document>();
            for (int i = 0; i < 3; i++) members.add(new Document("_id", i).append("host", "127.0.0.1:" + ports.get(i)));
            direct.getFirst().getDatabase("admin").runCommand(new Document("replSetInitiate",
                    new Document("_id", name).append("members", members)
                            // MongoDB 9 requires the election timeout to exceed the heartbeat interval (2 s by default).
                            .append("settings", new Document("electionTimeoutMillis", 2000).append("heartbeatIntervalMillis", 500))));
            String hosts = String.join(",", ports.stream().map(p -> "127.0.0.1:" + p).toList());
            uri = "mongodb://" + hosts + "/?replicaSet=" + name;
            client = connect(uri, 20);
            client.getDatabase("admin").runCommand(new Document("ping", 1));
            System.out.println("TEST_REPLICA_SET " + directory + " MongoDB=" + client.getDatabase("admin")
                    .runCommand(new Document("buildInfo", 1)).getString("version"));
        } catch (Exception | Error failure) { close(); throw failure; }
    }

    private static MongoClient connect(String uri, int seconds) {
        return MongoClients.create(MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri))
                .applicationName("bunny-isolated-verification").timeout(seconds, TimeUnit.SECONDS)
                .applyToClusterSettings(b -> b.serverSelectionTimeout(seconds, TimeUnit.SECONDS))
                .applyToSocketSettings(b -> b.connectTimeout(2, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS))
                .applyToConnectionPoolSettings(b -> b.maxSize(24).maxWaitTime(seconds, TimeUnit.SECONDS))
                .writeConcern(WriteConcern.MAJORITY).readConcern(ReadConcern.MAJORITY).build());
    }

    @Override public void close() {
        if (client != null) client.close();
        direct.forEach(MongoClient::close);
        // Only handles created by this fixture are stopped.
        processes.forEach(Process::destroy);
        for (var process : processes) {
            try { if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS); } }
            catch (InterruptedException interrupted) { process.destroyForcibly(); Thread.currentThread().interrupt(); }
        }
        // Each run writes hundreds of MB of database files; keeping them filled the disk (657 runs, 329 GB).
        // -Dbunny.test.keepData=true keeps one run's data and logs for diagnosis.
        if (!Boolean.getBoolean("bunny.test.keepData")) delete(directory);
    }

    /** Windows can hold a stopped server's files for a moment, so a few tries a second apart. Best effort. */
    private static void delete(Path root) {
        for (int attempt = 0; attempt < 5 && root != null && Files.exists(root); attempt++) {
            try (var paths = Files.walk(root)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (java.io.IOException stillLocked) { /* next attempt */ }
                });
            } catch (java.io.IOException | java.io.UncheckedIOException unreadable) { /* next attempt */ }
            if (Files.exists(root)) try { Thread.sleep(1000); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); return; }
        }
    }
}
