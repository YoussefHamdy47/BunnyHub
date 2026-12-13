package org.bunnys.bunnynexus.health;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.ReplaceOptions;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import org.bson.Document;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.mongodb.client.model.Filters.eq;

/**
 * Whether each console and deals source still works. Every refresh reports each source's success or failure; a source
 * with no success for longer than its limit is unhealthy. The owner gets one warning when a source turns unhealthy and
 * one note when it recovers, never more: the state is stored first ({@code SourceHealth} collection, one document per
 * source), so a restart never repeats a warning. Not thread-safe: each system reports from its own one thread, and
 * two systems never share a source.
 */
public final class SourceHealth {
    /** The bot's owner, who gets the warnings in production. */
    public static final String OWNER = "333644367539470337";
    /** The test server's review channel: where a test instance's warnings go instead (never a DM). */
    public static final String TEST_CHANNEL = "1576259641183174676", TEST_SERVER = "1043515676960247828";
    public static final Duration CONSOLE = Duration.ofHours(12), DEALS = Duration.ofHours(9), FREE_PLAY_POSTS = Duration.ofDays(15);

    /** One source: its stored name, what the owner reads, and how long it may go without a success. */
    public record Source(String id, String label, Duration limit) {}

    /**
     * What is stored per source. {@code since}: when it was first reported, the reference until a first success.
     * {@code alerted}: a warning was sent and no recovery note yet.
     */
    public record Row(String id, Instant since, Optional<Instant> lastSuccess, Optional<Instant> lastFailure, String lastProblem, boolean alerted) {
        Instant reference() { return lastSuccess.orElse(since); }
    }

    /** Where rows are kept; {@link Mongo} in production. */
    public interface Store {
        Optional<Row> find(String id);
        void save(Row row);
    }

    private final Map<String, Source> sources = new LinkedHashMap<>();
    private final Store store;
    private final Consumer<String> notify;

    public SourceHealth(Collection<Source> sources, Store store, Consumer<String> notify) {
        for (Source s : sources) this.sources.put(s.id(), s);
        this.store = store;
        this.notify = notify;
    }

    /** It worked; {@code at} is when (for a content source, when its newest content appeared). */
    public void success(String id, Instant at, Instant now) {
        var row = row(id, now);
        Instant last = row.lastSuccess().filter(s -> s.isAfter(at)).orElse(at);
        store.save(new Row(id, row.since(), Optional.of(last), row.lastFailure(), row.lastProblem(), row.alerted()));
    }

    public void failure(String id, String problem, Instant now) {
        var row = row(id, now);
        store.save(new Row(id, row.since(), row.lastSuccess(), Optional.of(now), clip(problem), row.alerted()));
    }

    /** Sends the warnings and recovery notes due now; returns how many were sent. */
    public int check(Instant now) {
        int sent = 0;
        for (Source source : sources.values()) {
            var found = store.find(source.id());
            if (found.isEmpty()) continue;
            var row = found.get();
            boolean unhealthy = !Duration.between(row.reference(), now).minus(source.limit()).isNegative();
            if (unhealthy == row.alerted()) continue;
            // Stored before sending: a failed save sends nothing, so nothing is ever sent twice.
            store.save(new Row(row.id(), row.since(), row.lastSuccess(), row.lastFailure(), row.lastProblem(), unhealthy));
            String text = unhealthy ? warning(source, row, now) : recovered(source);
            BunnyLog.warning("[Health] " + text.replace('\n', ' '));
            try { notify.accept(text); }
            catch (RuntimeException failure) { BunnyLog.warning("[Health] Notice not sent | " + FailureDiagnostics.describe(failure)); }
            sent++;
        }
        return sent;
    }

    /** Each source's last success, in the order the sources were given; sources that never worked are left out. */
    public Map<String, Instant> lastSuccesses() {
        Map<String, Instant> out = new LinkedHashMap<>();
        for (String id : sources.keySet()) store.find(id).flatMap(Row::lastSuccess).ifPresent(at -> out.put(id, at));
        return out;
    }

    /**
     * How one source stands, for pages. {@code stale}: past its limit without a success (the same rule as the
     * warning). A source never reported yet is not stale: it has not run.
     */
    public record Status(String id, String label, Optional<Instant> lastSuccess, boolean stale) {}

    /** Every source's status, in the order the sources were given. */
    public List<Status> statuses(Instant now) { return statuses(sources.values(), store, now); }

    /** The same for sources another system reports (deal stores), read from the shared store. */
    public static List<Status> statuses(Collection<Source> sources, Store store, Instant now) {
        List<Status> out = new ArrayList<>();
        for (Source s : sources) {
            var row = store.find(s.id());
            boolean stale = row.map(r -> !Duration.between(r.reference(), now).minus(s.limit()).isNegative()).orElse(false);
            out.add(new Status(s.id(), s.label(), row.flatMap(Row::lastSuccess), stale));
        }
        return out;
    }

    static String warning(Source source, Row row, Instant now) {
        String since = row.lastSuccess().map(s -> "Last success <t:" + s.getEpochSecond() + ":R>.").orElse("No success since <t:" + row.since().getEpochSecond() + ":R>.");
        String problem = row.lastProblem().isBlank() ? "" : " Last problem: " + row.lastProblem() + ".";
        return "Source warning: " + source.label() + " has not worked for " + hours(source.limit()) + ". " + since + problem;
    }

    static String recovered(Source source) { return "Source recovered: " + source.label() + " works again."; }

    private static String hours(Duration d) { return d.toDays() >= 2 ? d.toDays() + " days" : d.toHours() + " h"; }

    private Row row(String id, Instant now) {
        if (!sources.containsKey(id)) throw new IllegalArgumentException("Unknown source " + id);
        return store.find(id).orElseGet(() -> new Row(id, now, Optional.empty(), Optional.empty(), "", false));
    }

    private static String clip(String problem) {
        String p = problem == null ? "" : problem.replaceAll("[\\r\\n`*_~|<>@]", " ").strip();
        return p.length() > 160 ? p.substring(0, 160) : p;
    }

    /** {@code SourceHealth} in MongoDB. */
    public static final class Mongo implements Store {
        static final String COLLECTION = "SourceHealth";
        private final MongoCollection<Document> rows;

        public Mongo(MongoDatabase db) { rows = db.getCollection(COLLECTION); }

        @Override public Optional<Row> find(String id) {
            Document d = rows.find(eq("_id", id)).first();
            if (d == null) return Optional.empty();
            return Optional.of(new Row(id, d.getDate("since").toInstant(), Optional.ofNullable(d.getDate("lastSuccess")).map(Date::toInstant),
                    Optional.ofNullable(d.getDate("lastFailure")).map(Date::toInstant), Objects.requireNonNullElse(d.getString("lastProblem"), ""),
                    d.getBoolean("alerted", false)));
        }

        @Override public void save(Row r) {
            rows.replaceOne(eq("_id", r.id()), new Document("_id", r.id()).append("since", Date.from(r.since()))
                    .append("lastSuccess", r.lastSuccess().map(Date::from).orElse(null)).append("lastFailure", r.lastFailure().map(Date::from).orElse(null))
                    .append("lastProblem", r.lastProblem()).append("alerted", r.alerted()), new ReplaceOptions().upsert(true));
        }
    }

    /**
     * Where notices go: a DM to {@link #OWNER} in production; on a test instance, the test review channel (and the log),
     * never a DM.
     */
    public static Consumer<String> discord(Supplier<JDA> jda, boolean testInstance) {
        return text -> {
            JDA client = jda.get();
            if (client == null || client.getStatus() != JDA.Status.CONNECTED) throw new IllegalStateException("Discord not connected");
            if (testInstance) {
                var channel = client.getTextChannelById(TEST_CHANNEL);
                if (channel == null || !TEST_SERVER.equals(channel.getGuild().getId())) throw new IllegalStateException("test review channel not found");
                send(channel, "[Test] " + text);
                return;
            }
            client.openPrivateChannelById(OWNER).flatMap(dm -> dm.sendMessage(text).setAllowedMentions(List.of()))
                    .queue(null, e -> BunnyLog.warning("[Health] Owner DM failed | " + FailureDiagnostics.describe(e)));
        };
    }

    private static void send(TextChannel channel, String text) {
        channel.sendMessage(text).setAllowedMentions(List.of()).timeout(30, TimeUnit.SECONDS)
                .queue(null, e -> BunnyLog.warning("[Health] Test channel notice failed | " + FailureDiagnostics.describe(e)));
    }
}
