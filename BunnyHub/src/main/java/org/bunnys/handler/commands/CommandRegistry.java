package org.bunnys.handler.commands;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import org.bunnys.handler.BunnyHub;
import org.bunnys.utils.BunnyLog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.interactions.IntegrationType;
import net.dv8tion.jda.api.interactions.commands.Command;

/**
 * The live command table.
 *
 * <p>The parallel {@code BunnyMessageCommand} registry - a name map, an alias map, a
 * loader pass and a getter - has been removed. It had <b>zero</b> implementations in
 * this project, and with the Message Content intent gone it could never gain one:
 * prefix commands cannot be read at all. Mention invocations resolve against the same
 * {@link BunnyCommand} table slash commands use, so there is one source of truth for
 * what a command is.
 */
public class CommandRegistry {

    private final BunnyHub client;
    private record Routes(Map<String, BunnyCommand> commands, Map<String, BunnyCommand> aliases,
                          Map<String, BunnyCommand> userContexts) {
        static Routes empty() { return new Routes(Map.of(), Map.of(), Map.of()); }
    }
    private volatile Routes routes = Routes.empty();

    public BunnyCommand resolveUserContext(String name) { return routes.userContexts().get(name); }
    private final List<String> developerIds;
    private final List<String> developerIdsView;
    private final List<String> testServerIds;

    /** When set, every command is registered in this one server and the global list is cleared. */
    private final String commandGuildId;

    public CommandRegistry(BunnyHub client, List<String> developerIds, List<String> testServerIds) {
        this(client, developerIds, testServerIds, null);
    }

    public CommandRegistry(BunnyHub client, List<String> developerIds, List<String> testServerIds, String commandGuildId) {
        this.client = client;
        this.developerIds = List.copyOf(developerIds);
        this.developerIdsView = Collections.unmodifiableList(this.developerIds);
        this.testServerIds = List.copyOf(testServerIds);
        this.commandGuildId = commandGuildId == null || commandGuildId.isBlank() ? null : commandGuildId.strip();
    }

    public List<String> getTestServerIds() { return testServerIds; }

    /** Slash command name to Discord's command ID, filled after a successful global deploy. */
    private volatile Map<String, String> commandIds = Map.of();

    /**
     * Discord IDs of the deployed global slash commands, for clickable {@code </name:id>}
     * mentions. Empty until the first deploy succeeds; read-only.
     */
    public Map<String, String> getCommandIds() { return commandIds; }

    public synchronized void registerCommand(BunnyCommand command) {
        Objects.requireNonNull(command, "Command");
        if (command.getName() == null || command.getName().isBlank())
            throw new IllegalArgumentException("Command name is required.");
        String name = command.getName().toLowerCase(Locale.ROOT);
        Routes before = routes;
        Map<String, BunnyCommand> commands = new HashMap<>(before.commands());
        Map<String, BunnyCommand> aliases = new HashMap<>(before.aliases());
        Map<String, BunnyCommand> userContexts = new HashMap<>(before.userContexts());
        BunnyCommand existing = commands.get(name);
        if (existing == command) return;
        if (existing != null) throw new IllegalArgumentException("Duplicate command: " + name);
        String context = command.getUserContextName();
        if (context != null && userContexts.containsKey(context))
            throw new IllegalArgumentException("Duplicate user context command: " + context);
        // Validate Discord definitions before publishing any route.
        command.buildCommandDefinitions().forEach(data -> data.toData());
        registerAliases(command, name, commands, aliases);
        commands.put(name, command);
        if (context != null) userContexts.put(context, command);
        routes = new Routes(Map.copyOf(commands), Map.copyOf(aliases), Map.copyOf(userContexts));
    }
    /**
     * Records a command's aliases, refusing any that would be ambiguous.
     *
     * <p>An alias that collides with a real command name, or with an alias already
     * claimed by a different command, is dropped and logged rather than silently
     * shadowing whichever registered last. Reflective loading gives no ordering
     * guarantee, so "last one wins" would mean a convenience name that works or does not
     * depending on classpath order.
     */
    private void registerAliases(BunnyCommand command, String canonical, Map<String, BunnyCommand> commands, Map<String, BunnyCommand> aliases) {
        for (String alias : command.getAliases()) {
            if (commands.containsKey(alias)) {
                BunnyLog.warning("[CommandRegistry] Alias '" + alias + "' on '" + canonical
                        + "' is already a command name. Ignored.");
                continue;
            }

            BunnyCommand claimed = aliases.putIfAbsent(alias, command);
            if (claimed != null && claimed != command)
                BunnyLog.warning("[CommandRegistry] Alias '" + alias + "' is claimed by '"
                        + claimed.getName() + "'; '" + canonical + "' cannot also use it.");
        }
    }

    /**
     * A command by its name or one of its aliases, or null.
     *
     * <p>The one lookup both listeners use. Slash interactions always arrive under the
     * canonical name and hit the first map; only the mention path reaches the second.
     */
    public BunnyCommand resolveCommand(String name) {
        if (name == null || name.isEmpty())
            return null;

        String key = name.toLowerCase(Locale.ROOT);
        Routes current = routes;
        BunnyCommand direct = current.commands().get(key);

        return direct != null ? direct : current.aliases().get(key);
    }

    public void deployCommands() { deployCommands(client.getJDA()); }

    /**
     * Account-install commands only appear once "User Install" is ticked in the Developer Portal
     * (Installation → Installation Contexts); Discord accepts them silently either way, so say so in the log.
     */
    private void warnIfUserInstallOff(JDA jda) {
        if (routes.commands().values().stream().noneMatch(BunnyCommand::isUserInstallable)) return;
        jda.retrieveApplicationInfo().queue(info -> {
            if (!info.getIntegrationTypesConfig().containsKey(IntegrationType.USER_INSTALL))
                BunnyLog.warning("[CommandRegistry] Some commands are for account installs, but User Install is off in the"
                        + " Developer Portal (Installation → Installation Contexts); nobody can see them yet.");
        }, err -> BunnyLog.warning("[CommandRegistry] Could not check install settings | " + err.getClass().getSimpleName()));
    }

    public void deployCommands(JDA jda) {
        if (commandGuildId != null) { deployToOneGuild(jda); return; }
        List<CommandData> global = new ArrayList<>();
        Map<String, List<CommandData>> perGuild = new HashMap<>();

        for (String guildId : testServerIds) perGuild.put(guildId, new ArrayList<>());
        for (BunnyCommand command : routes.commands().values()) {
            if (command.isTestOnly())
                for (String guildId : testServerIds)
                    perGuild.computeIfAbsent(guildId, k -> new ArrayList<>()).addAll(command.buildCommandDefinitions());
            else
                global.addAll(command.buildCommandDefinitions());
        }

        warnIfUserInstallOff(jda);
        jda.updateCommands().addCommands(global).queue(
                ok -> {
                    Map<String, String> ids = new HashMap<>();
                    for (Command deployed : ok)
                        if (deployed.getType() == Command.Type.SLASH)
                            ids.put(deployed.getName(), deployed.getId());
                    commandIds = Map.copyOf(ids);
                    BunnyLog.success("[CommandRegistry] Registered " + global.size() + " global commands.");
                },
                err -> BunnyLog.error("[CommandRegistry] Global deploy failed", err));

        perGuild.forEach((guildId, list) -> {
            Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                BunnyLog.warning("[CommandRegistry] Test guild " + guildId + " is not reachable; skipped.");
                return;
            }
            // Still pushed when empty so removed test commands disappear from the guild;
            // only the log line is skipped.
            guild.updateCommands().addCommands(list).queue(
                    ok -> {
                        if (!list.isEmpty())
                            BunnyLog.success("[CommandRegistry] Registered " + list.size()
                                    + " test commands to " + guild.getName() + ".");
                    },
                    err -> BunnyLog.error("[CommandRegistry] Test command deploy failed for "
                            + guild.getName(), err));
        });
    }

    /** Every command in one server, nothing global: the global list is replaced by an empty one first. */
    static List<CommandData> guildOnlyDefinitions(Collection<BunnyCommand> commands) {
        List<CommandData> all = new ArrayList<>();
        for (BunnyCommand command : commands) all.addAll(command.buildCommandDefinitions());
        return all;
    }

    private void deployToOneGuild(JDA jda) {
        List<CommandData> all = guildOnlyDefinitions(routes.commands().values());
        warnIfUserInstallOff(jda);
        // Removes commands an earlier run registered globally, so they disappear from every other server.
        jda.updateCommands().queue(
                ok -> BunnyLog.success("[CommandRegistry] Global commands cleared; commands are registered in one server only."),
                err -> BunnyLog.error("[CommandRegistry] Clearing global commands failed", err));
        Guild guild = jda.getGuildById(commandGuildId);
        if (guild == null) {
            BunnyLog.warning("[CommandRegistry] Command server " + commandGuildId + " is not reachable; no commands registered.");
            return;
        }
        guild.updateCommands().addCommands(all).queue(
                ok -> {
                    Map<String, String> ids = new HashMap<>();
                    for (Command deployed : ok)
                        if (deployed.getType() == Command.Type.SLASH) ids.put(deployed.getName(), deployed.getId());
                    commandIds = Map.copyOf(ids);
                    BunnyLog.success("[CommandRegistry] Registered " + all.size() + " commands in " + guild.getName() + " only.");
                },
                err -> BunnyLog.error("[CommandRegistry] Command deploy failed for " + guild.getName(), err));
    }

    public synchronized int clearCommands() {
        int count = getCommandCount();
        routes = Routes.empty();
        return count;
    }

    public int getCommandCount() {
        Routes current = routes; return current.commands().size() + current.userContexts().size();
    }

    /**
     * The command table, read-only.
     *
     * <p>Was the live map. Every caller only reads it - the help menu, both listeners,
     * the autocomplete router - but handing out a mutable handle to the thing that
     * defines what the bot can do invites exactly one bug, and it would be a strange one
     * to track down.
     */
    public Map<String, BunnyCommand> getCommands() {
        return routes.commands();
    }

    /** Read-only, for the same reason. */
    public List<String> getDeveloperIds() {
        return developerIdsView;
    }
}
