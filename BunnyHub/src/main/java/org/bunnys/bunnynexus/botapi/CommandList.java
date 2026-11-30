package org.bunnys.bunnynexus.botapi;

import org.bunnys.handler.commands.BunnyCommand;
import org.bunnys.handler.commands.BunnySubcommand;
import org.bunnys.handler.commands.CommandRegistry;

import java.util.*;

/** The public slash commands for {@code /public/commands}, read once from the registry at startup (section 5.4). */
public final class CommandList {
    private CommandList() {}

    /** {@code /freegames setup}: what anyone types, and what it does. */
    public record Entry(String usage, String description) {}

    /** Every command a server member can see: no developer, test-only or age-restricted ones. Sorted by name. */
    public static List<Entry> from(CommandRegistry registry) {
        Map<String, BunnyCommand> unique = new TreeMap<>();
        for (BunnyCommand c : registry.getCommands().values()) unique.putIfAbsent(c.getName(), c);
        List<Entry> out = new ArrayList<>();
        for (BunnyCommand c : unique.values()) {
            if (c.isDeveloperOnly() || c.isTestOnly() || c.isNsfw()) continue;
            if (!c.hasBranches()) {
                out.add(new Entry("/" + c.getName(), c.getDescription()));
                continue;
            }
            for (BunnySubcommand s : new TreeMap<>(c.getSubcommands()).values())
                if (!s.isDeveloperOnly() && !s.isNsfw()) out.add(new Entry("/" + c.getName() + " " + s.getName(), s.getDescription()));
            for (var g : new TreeMap<>(c.getSubcommandGroups()).values())
                for (BunnySubcommand s : new TreeMap<>(g.getSubcommands()).values())
                    if (!s.isDeveloperOnly() && !s.isNsfw())
                        out.add(new Entry("/" + c.getName() + " " + g.getName() + " " + s.getName(), s.getDescription()));
        }
        return List.copyOf(out);
    }
}
