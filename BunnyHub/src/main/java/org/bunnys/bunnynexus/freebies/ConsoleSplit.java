package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Instant;
import java.util.*;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Splits the old single Console section into PlayStation, Xbox and Switch, once. Nobody loses anything and nobody gets
 * a kind of post they didn't have:
 * <ul>
 *   <li>Servers: each console row already has its own channel and role, so those stay exactly as they are. Each old
 *       in-game items row becomes one row per console, with the same channel, role and reminder settings. Each PS Plus
 *       row (which sent monthly games and Game Catalog posts) also gets a PS Plus Extra catalog row. A server that had
 *       only some consoles ticked keeps exactly those.</li>
 *   <li>DMs: a person who had Console gets PlayStation, Xbox and Switch (the same free games as before), with a new
 *       version so a page open on the old settings reloads instead of saving over them.</li>
 *   <li>Deal boards: each console's ping role starts as the old single role.</li>
 * </ul>
 * Runs at startup before anything sends. Every step is safe to repeat; a flag stops it running again once it finished
 * (so a server that later turns the catalog off never gets it back). {@code -Dbunny.console.split=dry} only counts.
 */
public final class ConsoleSplit {
    private ConsoleSplit() {}

    public static final String MODE_PROPERTY = "bunny.console.split", FLAG_COLLECTION = "ConsoleNewsState", FLAG_ID = "split";
    static final String SUBSCRIPTIONS = FreebieSubscriptions.COLLECTION, DMS = FreebieDmSubscribers.COLLECTION, BOARDS = "DealBoards";
    /** The DM codes of the three consoles, in order. */
    static final List<String> CONSOLE_CODES = FreebieSection.CONSOLES.stream().map(s -> String.valueOf(s.code())).toList();
    static final List<String> COPIED = List.of("guildId", "channelId", "roleId", "reminderHours", "reminderPing");

    /**
     * What a run found ({@code dry}) or changed. {@code itemRows}: old in-game items rows (each becomes three);
     * {@code psPlusRows}: PS Plus rows given a catalog row; {@code dmRows}: DM settings with Console;
     * {@code dealBoards}: boards with a ping role; {@code alreadyDone}: the flag was set, nothing looked at.
     */
    public record Report(boolean dry, boolean alreadyDone, long itemRows, long itemRowsAdded, long psPlusRows, long catalogRowsAdded,
                         long dmRows, long dealBoards) {
        String line() {
            if (alreadyDone) return "[Console split] Already done; nothing to do.";
            return "[Console split] " + (dry ? "Dry run (nothing written): " : "Done: ")
                    + itemRows + " in-game items row(s)" + (dry ? "" : " -> " + itemRowsAdded + " per-console row(s)")
                    + ", " + psPlusRows + " PS Plus row(s)" + (dry ? "" : " -> " + catalogRowsAdded + " catalog row(s)")
                    + ", " + dmRows + " DM setting(s) with Console, " + dealBoards + " deal board(s) with a ping role.";
        }
    }

    /** Set once a run (or dry count) finished in this process, so {@link #ensure} stops asking the database. */
    private static volatile boolean finished;

    /**
     * At startup: runs (or counts, with {@code -Dbunny.console.split=dry}) and logs one line. A failure is logged and
     * {@link #ensure} tries again on the console news check, so a database hiccup at boot doesn't leave the old
     * in-game items and PS Plus catalog settings unsent until the next restart.
     */
    public static Optional<Report> atStartup(MongoDatabase db) {
        try {
            var report = run(db, "dry".equalsIgnoreCase(System.getProperty(MODE_PROPERTY)), Instant.now());
            if (!report.alreadyDone()) BunnyLog.success(report.line());
            finished = true;
            return Optional.of(report);
        } catch (RuntimeException failure) {
            BunnyLog.error("[Console split] Failed; it is tried again on the next console news check. Until then old in-game items"
                    + " and PS Plus catalog settings get nothing; free games, DMs and deal pings are not affected | " + FailureDiagnostics.describe(failure));
            return Optional.empty();
        }
    }

    /** {@link #atStartup} unless it already finished in this process; true when it has. */
    public static boolean ensure(MongoDatabase db) {
        return finished || atStartup(db).isPresent();
    }

    /** Tests only: forget that a run finished. */
    static void forgetForTests() { finished = false; }

    public static Report run(MongoDatabase db, boolean dry, Instant now) {
        var flags = db.getCollection(FLAG_COLLECTION);
        if (flags.countDocuments(eq("_id", FLAG_ID)) > 0) return new Report(dry, true, 0, 0, 0, 0, 0, 0);
        var subs = db.getCollection(SUBSCRIPTIONS);
        var dms = db.getCollection(DMS);
        var boards = db.getCollection(BOARDS);
        var items = subs.find(eq("store", FreebieStore.CONSOLE_ITEMS.id())).into(new ArrayList<>());
        var psPlus = subs.find(eq("store", FreebieStore.PS_PLUS.id())).into(new ArrayList<>());
        long dmRows = dms.countDocuments(eq("sections", String.valueOf(FreebieSection.LEGACY_CONSOLE)));
        long dealBoards = boards.countDocuments(and(ne("pingRole", null), exists("consoleRoles", false)));
        if (dry) return new Report(true, false, items.size(), 0, psPlus.size(), 0, dmRows, dealBoards);

        long itemsAdded = 0, catalogAdded = 0;
        // A: one in-game items row per console, then the old row goes.
        for (Document row : items) {
            for (FreebieSection console : FreebieSection.CONSOLES)
                if (copy(subs, row, FreebieStore.items(console), now)) itemsAdded++;
            subs.deleteOne(and(eq("_id", row.get("_id")), eq("store", FreebieStore.CONSOLE_ITEMS.id())));
        }
        // B: PS Plus sent monthly games and Game Catalog posts; both stay.
        for (Document row : psPlus) if (copy(subs, row, FreebieStore.PS_PLUS_CATALOG, now)) catalogAdded++;
        // D: Console in DMs becomes the three consoles, with a new version.
        for (Document row : dms.find(eq("sections", String.valueOf(FreebieSection.LEGACY_CONSOLE))).into(new ArrayList<>()))
            dms.updateOne(and(eq("_id", row.get("_id")), eq("sections", String.valueOf(FreebieSection.LEGACY_CONSOLE))),
                    combine(set("sections", withConsoles(row.getList("sections", String.class, List.of()))),
                            set("rev", FreebieDmGate.random()), set("updatedAt", Date.from(now))));
        // E: each console's deal ping role starts as the old one.
        for (Document board : boards.find(and(ne("pingRole", null), exists("consoleRoles", false))).into(new ArrayList<>())) {
            String role = board.getString("pingRole");
            boards.updateOne(and(eq("_id", board.get("_id")), exists("consoleRoles", false)),
                    set("consoleRoles", new Document("playstation", role).append("xbox", role).append("nintendo", role)));
        }
        flags.updateOne(eq("_id", FLAG_ID), new Document("$setOnInsert", new Document("at", Date.from(now))), new UpdateOptions().upsert(true));
        return new Report(false, false, items.size(), itemsAdded, psPlus.size(), catalogAdded, dmRows, dealBoards);
    }

    /** {@code codes} with Console replaced by the three consoles, in section order, each once. */
    static List<String> withConsoles(List<String> codes) {
        Set<FreebieSection> sections = EnumSet.noneOf(FreebieSection.class);
        for (String code : codes) sections.addAll(FreebieSection.decode(code));
        List<String> out = new ArrayList<>();
        for (FreebieSection s : FreebieSection.values()) if (sections.contains(s)) out.add(String.valueOf(s.code()));
        return out;
    }

    /** Adds {@code store} for the row's channel with the same settings, unless that channel has it; true when added. */
    private static boolean copy(MongoCollection<Document> subs, Document row, FreebieStore store, Instant now) {
        String guild = row.getString("guildId"), channel = row.getString("channelId");
        var fields = new Document("schemaVersion", 1).append("store", store.id()).append("updatedBy", "console-split").append("updatedAt", Date.from(now));
        for (String f : COPIED) if (row.containsKey(f)) fields.append(f, row.get(f));
        var result = subs.updateOne(eq("_id", FreebieSubscriptions.id(guild, channel, store)), new Document("$setOnInsert", fields),
                new UpdateOptions().upsert(true));
        return result.getUpsertedId() != null;
    }
}
