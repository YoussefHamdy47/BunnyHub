package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.handler.commands.CommandLinks;

import java.util.Set;
import java.util.function.Predicate;

/**
 * Personal free-game DM alerts (docs/WEBSITE_DESIGN.md section 7.4). The rules themselves (at least one section, DMs
 * enabled, capacity, one setup at a time, the consent DM must arrive) live in {@link FreebieDmService}; this turns its
 * answers into {@link SettingResult}s with the wording the Discord buttons have always used, so the Bot API answers
 * the same.
 */
public final class DmSettings {
    private DmSettings() {}

    /** A user's DM alerts as {@code /free-games dms} shows them: whether DMs run at all, and the sections, when subscribed. */
    public record Status(boolean enabled, java.util.Optional<Set<FreebieSection>> sections) {}

    public static Status status(FreebieDmService dms, String userId) { return new Status(dms.enabled(), dms.current(userId)); }

    /** Subscribes or changes the sections; {@code consent} sends the confirmation DM and says whether Discord took it. */
    public static SettingResult subscribe(FreebieDmService dms, String userId, Set<FreebieSection> sections, Predicate<MessageCreateData> consent) {
        var result = dms.subscribe(userId, sections, consent);
        String text = text(result, sections);
        return result == FreebieDmService.Subscribed.SUBSCRIBED || result == FreebieDmService.Subscribed.EDITED
                ? new SettingResult.Saved(text, true) : new SettingResult.Refused(text);
    }

    /** What each outcome says. */
    public static String text(FreebieDmService.Subscribed result, Set<FreebieSection> sections) {
        return switch (result) {
            case SUBSCRIBED -> "**Free-game DMs are on** for **" + org.bunnys.bunnynexus.freebies.FreebieDm.labels(sections) + "**. Check your DMs for the confirmation.";
            case EDITED -> "**Saved.** Your free-game DMs now cover **" + org.bunnys.bunnynexus.freebies.FreebieDm.labels(sections) + "**.";
            case FULL -> "Free-game DMs are full right now. Try again later, or follow a server's free-games channel instead.";
            case DISABLED -> "Personal DM alerts are turned off right now.";
            case BUSY -> "Your subscription is still being set up. Try again in a minute.";
            case DM_REFUSED -> "**I couldn't DM you, so nothing was saved.** Allow **direct messages from server members** "
                    + CommandLinks.render("(Privacy Settings for a server we share), then run `/free-games dms` again.");
        };
    }

    /** Turns the user's own DMs off; only ever their own subscription. */
    public static SettingResult unsubscribe(FreebieDmService dms, String userId) {
        return dms.unsubscribe(userId)
                ? new SettingResult.Saved(CommandLinks.render("Done. You won't get free-game DMs any more. `/free-games dms` turns them back on."), true)
                : new SettingResult.Saved("You aren't subscribed to free-game DMs.", false);
    }
}
