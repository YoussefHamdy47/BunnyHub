package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;
import java.time.Instant;
import java.util.*;
import static com.mongodb.client.model.Filters.*;

/**
 * Where each server wants free games posted: one document per guild + channel + launcher, carrying the role to
 * ping. A server may use at most {@link #MAX_CHANNELS_PER_GUILD} channels, each with any number of launchers.
 */
public final class FreebieSubscriptions {
    public static final String COLLECTION = "FreebieSubscriptions";
    /**
     * {@code freebie_role:<role>}: toggles a saved ping role on whoever presses it (FreebieRoleButtons). Used by the role
     * picker, free-game posts and the Deals Board.
     */
    public static final String ROLE_BUTTON = "freebie_role";
    /** The label of the role button on free-game and console posts; pressing it again removes the role. */
    public static final String ROLE_BUTTON_LABEL = "Toggle Free Game Alerts";
    /** The same button on the Deals Board. */
    public static final String DEALS_ROLE_BUTTON_LABEL = "Ping Me for Deals";
    public static final int MAX_CHANNELS_PER_GUILD = 5;
    /** Every launcher in every allowed channel; bounds per-server reads. */
    public static final int MAX_PER_GUILD = MAX_CHANNELS_PER_GUILD * FreebieStore.values().length;

    /**
     * {@code reminderHours}: ending-soon reminder for the section (0 = off, the default; 6 or 24).
     * {@code reminderPing}: the reminder pings the saved role too (off by default; set only by the dashboard form).
     */
    public record Subscription(String guildId, String channelId, FreebieStore store, Optional<String> roleId, int reminderHours,
                               boolean reminderPing) {
        public Subscription(String guildId, String channelId, FreebieStore store, Optional<String> roleId, int reminderHours) {
            this(guildId, channelId, store, roleId, reminderHours, false);
        }
        public Subscription(String guildId, String channelId, FreebieStore store, Optional<String> roleId) {
            this(guildId, channelId, store, roleId, 0);
        }
    }
    /** Ending-soon reminder choices, stored per section on each of its subscriptions; 0 is off. */
    public static final List<Integer> REMINDER_CHOICES = List.of(0, 24, 6);
    public record Audience(int channels, int guilds) {}
    public enum SaveResult { CREATED, UPDATED, LIMIT_REACHED }
    public record ChannelChange(SaveResult result, Set<FreebieStore> added, Set<FreebieStore> removed) {}

    private final MongoCollection<Document> subscriptions;
    private final FreebieRolePickers rolePickers;
    /** For {@link #setSection}: one transaction, so a section is never left in both its old and new channel. */
    private final java.util.function.Supplier<com.mongodb.client.ClientSession> sessions;

    public FreebieSubscriptions(MongoDatabase db) { this(db, null); }

    /** @param sessions when given, a section save is one transaction (audit finding 3); without them (tests) it is not */
    public FreebieSubscriptions(MongoDatabase db, java.util.function.Supplier<com.mongodb.client.ClientSession> sessions) {
        subscriptions = db.getCollection(COLLECTION);
        rolePickers = new FreebieRolePickers(db);
        this.sessions = sessions;
    }

    /** Where this server's public role picker was last posted. */
    public FreebieRolePickers rolePickers() { return rolePickers; }

    public void installIndexes() {
        subscriptions.createIndex(Indexes.ascending("store", "_id"), new IndexOptions().name("subscription_store"));
        subscriptions.createIndex(Indexes.ascending("guildId"), new IndexOptions().name("subscription_guild"));
    }

    public static String id(String guildId, String channelId, FreebieStore store) {
        return guildId + ":" + channelId + ":" + store.id();
    }

    public List<Subscription> forGuild(String guildId) {
        return subscriptions.find(eq("guildId", guildId)).sort(Sorts.ascending("_id")).limit(MAX_PER_GUILD * 2)
                .map(FreebieSubscriptions::read).into(new ArrayList<>());
    }

    /** Streams every channel subscribed to {@code store}, in a stable order. */
    public Iterable<Subscription> forStore(FreebieStore store) {
        return subscriptions.find(eq("store", store.id())).sort(Sorts.ascending("_id")).map(FreebieSubscriptions::read);
    }

    /** Counted in the database: review edits run every minute while sending, and must not stream every row here. */
    public Audience audience(FreebieStore store) {
        Document totals = subscriptions.aggregate(List.of(Aggregates.match(eq("store", store.id())),
                Aggregates.group("$guildId", Accumulators.sum("channels", 1)),
                Aggregates.group(null, Accumulators.sum("channels", "$channels"), Accumulators.sum("guilds", 1)))).first();
        return totals == null ? new Audience(0, 0)
                : new Audience(((Number) totals.get("channels")).intValue(), ((Number) totals.get("guilds")).intValue());
    }

    /** Adds one launcher to a channel, or updates its role. */
    public SaveResult save(Subscription s, String actorId, Instant now) {
        boolean exists = subscriptions.find(eq("_id", id(s.guildId(), s.channelId(), s.store()))).first() != null;
        boolean newChannel = !exists && !channels(s.guildId()).contains(s.channelId());
        if (newChannel && !roomForChannel(s.guildId())) return SaveResult.LIMIT_REACHED;
        upsert(s, actorId, now);
        if (newChannel && !keepWithinLimit(s.guildId(), s.channelId())) return SaveResult.LIMIT_REACHED;
        return exists ? SaveResult.UPDATED : SaveResult.CREATED;
    }

    /**
     * Makes {@code stores} the exact launcher set of one channel, all pinging {@code roleId}: missing ones are
     * added, unticked ones removed, kept ones get the new role. An empty set is refused; use removal instead.
     */
    public ChannelChange setChannelStores(String guildId, String channelId, Set<FreebieStore> stores,
                                          Optional<String> roleId, String actorId, Instant now) {
        if (stores.isEmpty()) throw new IllegalArgumentException("Pick at least one launcher.");
        Set<FreebieStore> before = EnumSet.noneOf(FreebieStore.class);
        for (Subscription s : forGuild(guildId)) if (s.channelId().equals(channelId)) before.add(s.store());
        boolean newChannel = before.isEmpty();
        if (newChannel && !roomForChannel(guildId)) return new ChannelChange(SaveResult.LIMIT_REACHED, Set.of(), Set.of());

        Set<FreebieStore> removed = EnumSet.noneOf(FreebieStore.class);
        for (FreebieStore store : before) if (!stores.contains(store)) removed.add(store);
        if (!removed.isEmpty())
            subscriptions.deleteMany(and(eq("guildId", guildId), eq("channelId", channelId),
                    in("store", removed.stream().map(FreebieStore::id).toList())));
        for (FreebieStore store : stores) upsert(new Subscription(guildId, channelId, store, roleId), actorId, now);
        if (newChannel && !keepWithinLimit(guildId, channelId))
            return new ChannelChange(SaveResult.LIMIT_REACHED, Set.of(), Set.of());

        Set<FreebieStore> added = EnumSet.copyOf(stores);
        added.removeAll(before);
        return new ChannelChange(newChannel ? SaveResult.CREATED : SaveResult.UPDATED, added, removed);
    }

    /**
     * Dashboard save for one section: {@code stores} (only this section's launchers count) all go to one channel
     * pinging {@code roleId}; the section's launchers anywhere else, and the unticked ones, are removed. Other
     * sections are untouched. The channel limit is judged on the channels in use after the change, so moving a
     * section out of a channel it had to itself frees that slot.
     */
    public SaveResult setSection(String guildId, FreebieSection section, String channelId, Set<FreebieStore> stores,
                                 Optional<String> roleId, String actorId, Instant now) {
        return setSection(guildId, section, channelId, stores, roleId, null, actorId, now);
    }

    /** As above; a non-null {@code reminderHours} also sets the section's ending-soon reminder (null keeps it). */
    public SaveResult setSection(String guildId, FreebieSection section, String channelId, Set<FreebieStore> stores,
                                 Optional<String> roleId, Integer reminderHours, String actorId, Instant now) {
        return setSection(guildId, section, channelId, stores, roleId, false, reminderHours, actorId, now);
    }

    /**
     * As above. {@code keepLauncherPings}: launchers already in the section keep the ping each has (set with
     * {@link #setStoreRole}); only newly ticked launchers get {@code roleId}.
     */
    public SaveResult setSection(String guildId, FreebieSection section, String channelId, Set<FreebieStore> stores,
                                 Optional<String> roleId, boolean keepLauncherPings, Integer reminderHours,
                                 String actorId, Instant now) {
        return setSection(guildId, section, channelId, stores, roleId, keepLauncherPings, reminderHours, null, actorId, now);
    }

    /** As above; a non-null {@code reminderPing} also sets whether the section's reminder pings (null keeps it). */
    public SaveResult setSection(String guildId, FreebieSection section, String channelId, Set<FreebieStore> stores,
                                 Optional<String> roleId, boolean keepLauncherPings, Integer reminderHours, Boolean reminderPing,
                                 String actorId, Instant now) {
        if (reminderHours != null && !REMINDER_CHOICES.contains(reminderHours))
            throw new IllegalArgumentException("Unsupported reminder setting.");
        List<String> wanted = section.allStores().stream().filter(stores::contains).map(FreebieStore::id).toList();
        if (wanted.isEmpty()) throw new IllegalArgumentException("Pick at least one launcher; use clearSection to turn it off.");
        if (sessions == null) return setSection(null, guildId, section, channelId, wanted, roleId, keepLauncherPings, reminderHours, reminderPing, actorId, now);
        try (var session = sessions.get()) {
            return session.withTransaction(() -> setSection(session, guildId, section, channelId, wanted, roleId, keepLauncherPings,
                    reminderHours, reminderPing, actorId, now));
        } catch (OverLimit full) {
            return SaveResult.LIMIT_REACHED;
        }
    }

    /** Rolls a section save back: another admin filled the last channel slot meanwhile. */
    private static final class OverLimit extends RuntimeException {
        OverLimit() { super(null, null, false, false); }
    }

    /** The section save itself; every read and write in {@code session} when there is one, so it commits or not at all. */
    private SaveResult setSection(com.mongodb.client.ClientSession session, String guildId, FreebieSection section, String channelId,
                                  List<String> wanted, Optional<String> roleId, boolean keepLauncherPings, Integer reminderHours,
                                  Boolean reminderPing, String actorId, Instant now) {
        List<String> sectionIds = section.allStores().stream().map(FreebieStore::id).toList();
        List<Subscription> current = session == null ? forGuild(guildId)
                : subscriptions.find(session, eq("guildId", guildId)).sort(Sorts.ascending("_id")).limit(MAX_PER_GUILD * 2)
                        .map(FreebieSubscriptions::read).into(new ArrayList<>());
        Set<String> after = new HashSet<>(Set.of(channelId));
        for (Subscription s : current) if (s.store().section() != section) after.add(s.channelId());
        if (after.size() > MAX_CHANNELS_PER_GUILD) return SaveResult.LIMIT_REACHED;
        boolean newChannel = current.stream().noneMatch(s -> s.channelId().equals(channelId));

        Map<FreebieStore, Optional<String>> kept = new EnumMap<>(FreebieStore.class);
        if (keepLauncherPings) for (Subscription s : current) if (s.store().section() == section) kept.putIfAbsent(s.store(), s.roleId());
        for (String id : wanted) {
            FreebieStore store = FreebieStore.byId(id).orElseThrow();
            upsert(session, new Subscription(guildId, channelId, store, kept.getOrDefault(store, roleId)), reminderHours, reminderPing, actorId, now);
        }
        var stale = and(eq("guildId", guildId), in("store", sectionIds), or(ne("channelId", channelId), nin("store", wanted)));
        if (session == null) subscriptions.deleteMany(stale);
        else subscriptions.deleteMany(session, stale);
        // Same race rule as save(): if another admin filled the last slot meanwhile, the newcomer backs out.
        if (newChannel && session == null && !keepWithinLimit(guildId, channelId)) return SaveResult.LIMIT_REACHED;
        if (newChannel && session != null) {
            Set<String> channels = subscriptions.distinct(session, "channelId", eq("guildId", guildId), String.class).into(new HashSet<>());
            if (channels.size() > MAX_CHANNELS_PER_GUILD) throw new OverLimit();
        }
        return newChannel ? SaveResult.CREATED : SaveResult.UPDATED;
    }

    /** One launcher's ping, in every channel of the server that posts it. Returns how many settings changed. */
    public long setStoreRole(String guildId, FreebieStore store, Optional<String> roleId, String actorId, Instant now) {
        return subscriptions.updateMany(and(eq("guildId", guildId), eq("store", store.id())),
                Updates.combine(Updates.set("roleId", roleId.orElse(null)), Updates.set("updatedBy", actorId),
                        Updates.set("updatedAt", Date.from(now)))).getMatchedCount();
    }

    /** Turns one section off in every channel of the server. */
    public long clearSection(String guildId, FreebieSection section) {
        return subscriptions.deleteMany(and(eq("guildId", guildId),
                in("store", section.allStores().stream().map(FreebieStore::id).toList()))).getDeletedCount();
    }

    /** Removes one launcher from a channel, or every launcher in the channel when {@code store} is empty. */
    public long remove(String guildId, String channelId, Optional<FreebieStore> store) {
        Bson filter = and(eq("guildId", guildId), eq("channelId", channelId));
        if (store.isPresent()) filter = and(filter, eq("store", store.get().id()));
        return subscriptions.deleteMany(filter).getDeletedCount();
    }

    /** The bot was removed from the server: its alert settings are no longer deliverable. */
    public long removeGuild(String guildId) {
        rolePickers.forget(guildId);
        return subscriptions.deleteMany(eq("guildId", guildId)).getDeletedCount();
    }

    /** The ping role was deleted: those settings keep posting, without a ping. */
    public long clearRole(String guildId, String roleId) {
        return subscriptions.updateMany(and(eq("guildId", guildId), eq("roleId", roleId)),
                Updates.set("roleId", null)).getModifiedCount();
    }

    /** The fields {@link #all} reads: destination and launcher only. */
    static final List<String> DESTINATION_FIELDS = List.of("guildId", "channelId", "store", "roleId");

    /**
     * Every setting in a stable order, at most {@code limit}, with only {@link #DESTINATION_FIELDS} (reminder settings
     * read as their defaults); for the deleted channel/role sweep and bot announcements.
     */
    List<Subscription> all(int limit) {
        return subscriptions.find().projection(Projections.include(DESTINATION_FIELDS)).sort(Sorts.ascending("_id")).limit(limit)
                .map(FreebieSubscriptions::read).into(new ArrayList<>());
    }

    private Set<String> channels(String guildId) {
        return subscriptions.distinct("channelId", eq("guildId", guildId), String.class).into(new HashSet<>());
    }

    private boolean roomForChannel(String guildId) {
        return channels(guildId).size() < MAX_CHANNELS_PER_GUILD;
    }

    /**
     * Two admins adding different channels at the same moment can both pass the pre-check. Whoever finds the
     * server over the limit afterwards backs its channel out again, so the limit holds without a lock.
     */
    private boolean keepWithinLimit(String guildId, String channelId) {
        if (channels(guildId).size() <= MAX_CHANNELS_PER_GUILD) return true;
        subscriptions.deleteMany(and(eq("guildId", guildId), eq("channelId", channelId)));
        return false;
    }

    private void upsert(Subscription s, String actorId, Instant now) { upsert(s, null, null, actorId, now); }

    /** Sets the saved fields and keeps any other (such as the section's reminder) unless a reminder value is given. */
    private void upsert(Subscription s, Integer reminderHours, Boolean reminderPing, String actorId, Instant now) {
        upsert(null, s, reminderHours, reminderPing, actorId, now);
    }

    private void upsert(com.mongodb.client.ClientSession session, Subscription s, Integer reminderHours, Boolean reminderPing, String actorId,
                        Instant now) {
        String id = id(s.guildId(), s.channelId(), s.store());
        var fields = new Document("schemaVersion", 1).append("guildId", s.guildId())
                .append("channelId", s.channelId()).append("store", s.store().id()).append("roleId", s.roleId().orElse(null))
                .append("updatedBy", actorId).append("updatedAt", Date.from(now));
        if (reminderHours != null) fields.append("reminderHours", reminderHours);
        if (reminderPing != null) fields.append("reminderPing", reminderPing);
        if (session == null) subscriptions.updateOne(eq("_id", id), new Document("$set", fields), new UpdateOptions().upsert(true));
        else subscriptions.updateOne(session, eq("_id", id), new Document("$set", fields), new UpdateOptions().upsert(true));
    }

    /** One subscription by its key; empty when the channel no longer posts that launcher. */
    public Optional<Subscription> find(String guildId, String channelId, FreebieStore store) {
        return Optional.ofNullable(subscriptions.find(eq("_id", id(guildId, channelId, store))).first()).map(FreebieSubscriptions::read);
    }

    /** Channels posting {@code store} with an ending-soon reminder on, keyed by channel ID. */
    Map<String, Subscription> withReminders(FreebieStore store) {
        Map<String, Subscription> byChannel = new HashMap<>();
        for (var s : subscriptions.find(and(eq("store", store.id()), in("reminderHours", 6, 24))).map(FreebieSubscriptions::read))
            byChannel.put(s.channelId(), s);
        return byChannel;
    }

    private static Subscription read(Document d) {
        Object hours = d.get("reminderHours");
        return new Subscription(d.getString("guildId"), d.getString("channelId"),
                FreebieStore.byId(d.getString("store")).orElse(FreebieStore.OTHER), Optional.ofNullable(d.getString("roleId")),
                hours instanceof Number n ? n.intValue() : 0, d.getBoolean("reminderPing", false));
    }
}
