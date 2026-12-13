package org.bunnys.bunnynexus.settings;

import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.util.*;

/**
 * The server settings writes the website may make (docs/WEBSITE_DESIGN.md sections 4.1, 5.4 and 7.5), each the same
 * action as a Discord dashboard control and run by the same shared service ({@link GuildFreebieSettings},
 * {@link DealBoardSettings}). Every write names the version {@code v} its page showed: when the server's settings
 * changed since, nothing runs and the fresh settings come back ({@link Conflict}). A successful write is recorded in
 * {@link WebAudit}. The Bot API sees only this interface; {@link LiveWebSettings} is the running bot's.
 */
public interface WebSettings {
    /** Who is writing: the session's Discord user. Access was checked live just before (section 7.3). */
    record Actor(String userId, String name) {}

    sealed interface Outcome permits Done, Refused, Conflict, Unavailable, DiscordFailed {}
    /** Saved; {@code summary} is plain text, {@code after} the settings now. */
    record Done(String summary, GuildSettingsView.Snapshot after) implements Outcome {}
    /** A Discord rule said no; {@code reason} is the shared service's wording, as plain text. Nothing was saved. */
    record Refused(String reason) implements Outcome {}
    /** {@code v} no longer matches; nothing ran. */
    record Conflict(GuildSettingsView.Snapshot current) implements Outcome {}
    /** Can't run right now (starting, Discord didn't answer, another write to this server is still running). */
    record Unavailable(String message) implements Outcome {}
    /**
     * Discord failed partway through (audit finding 4): {@code message} says what was made before it stopped, and
     * {@code current} is the settings now. A partial result is audited; trying again reuses what exists.
     */
    record DiscordFailed(String message, Optional<GuildSettingsView.Snapshot> current) implements Outcome {}

    /** Section form (parity row 2). Reminder hours are one of {@code FreebieSubscriptions.REMINDER_CHOICES}. */
    record SectionChange(FreebieSection section, String channelId, Optional<String> roleId, Set<FreebieStore> launchers,
                         boolean keepLauncherPings, int reminderHours, boolean reminderPing, FreebieCatchUp post) {}

    /** Deals Board form (parity row 10). An empty {@code pingStores} means every launcher, as in Discord. */
    /** {@code roleId}: the PC launchers' ping role; {@code consoleRoles}: each console's (empty for none). */
    record DealsChange(String channelId, DealRepository.Style style, Optional<String> roleId, Set<DealStore> pingStores, int pingEveryHours,
                       Map<DealStore, Optional<String>> consoleRoles) {
        public DealsChange {
            Map<DealStore, Optional<String>> c = new EnumMap<>(DealStore.class);
            for (DealStore s : DealStore.values()) if (s.console()) c.put(s, consoleRoles.getOrDefault(s, Optional.empty()));
            consoleRoles = Collections.unmodifiableMap(c);
        }
        /** One role for every launcher (a client before contract v9). */
        public DealsChange(String channelId, DealRepository.Style style, Optional<String> roleId, Set<DealStore> pingStores, int pingEveryHours) {
            this(channelId, style, roleId, pingStores, pingEveryHours, same(roleId));
        }
        static Map<DealStore, Optional<String>> same(Optional<String> role) {
            Map<DealStore, Optional<String>> out = new EnumMap<>(DealStore.class);
            for (DealStore s : DealStore.values()) if (s.console()) out.put(s, role);
            return out;
        }
    }

    Outcome saveSection(String guildId, String v, Actor actor, SectionChange change);
    Outcome turnOffSection(String guildId, String v, Actor actor, FreebieSection section);
    Outcome launcherPing(String guildId, String v, Actor actor, FreebieStore launcher, Optional<String> roleId);
    Outcome postRolePicker(String guildId, String v, Actor actor, String channelId);
    Outcome saveDealsBoard(String guildId, String v, Actor actor, DealsChange change);
    Outcome turnOffDealsBoard(String guildId, String v, Actor actor);
    Outcome dealsAutoSetup(String guildId, String v, Actor actor);
    /** "Set Up Everything"; {@code reuseExisting}: use the free-game channels and roles found (Discord's default) or none. */
    Outcome setUpEverything(String guildId, String v, Actor actor, boolean reuseExisting);

    /** The server's last {@link WebAudit#SHOWN} changes, newest first. */
    List<WebAudit.Change> recent(String guildId);
}
