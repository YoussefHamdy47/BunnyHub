package org.bunnys.bunnynexus.settings;

import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The settings forms' own rules (docs/WEBSITE_DESIGN.md section 5.5; moved out of the Bot API after the 2026-12-01
 * audit): which combinations a section or Deals Board form can hold. Discord's forms can't break them, because their
 * choices are built from the same values ({@link FreebieSubscriptions#REMINDER_CHOICES},
 * {@link DealRepository.Ping#CHOICES}, a section's launchers, {@link FreebieCatchUp}); a website request is typed, so
 * the Bot API checks it here and answers 400 with the text, naming the field.
 */
public final class SettingsForms {
    private SettingsForms() {}

    /** The section form's "Post current games now" choices, by their website names. */
    public static final Map<String, FreebieCatchUp> POST_CURRENT = Map.of("auto", FreebieCatchUp.AUTO, "yes", FreebieCatchUp.ON, "no", FreebieCatchUp.OFF);

    /** Why a section form can't hold this; empty when it can. The text names the field. */
    public static Optional<String> sectionProblem(FreebieSection section, Set<FreebieStore> launchers, Optional<String> roleId, int reminderHours,
                                                  boolean reminderPing, boolean keepLauncherPings) {
        if (launchers.isEmpty()) return Optional.of("launchers needs at least one launcher; DELETE turns the section off");
        for (FreebieStore store : launchers)
            if (store.section() != section) return Optional.of("launchers: " + store.id() + " is not a " + section.label() + " launcher");
        if (!FreebieSubscriptions.REMINDER_CHOICES.contains(reminderHours))
            return Optional.of("reminderHours must be one of " + FreebieSubscriptions.REMINDER_CHOICES);
        // Discord's reminder choice is "off", "6 h", "6 h with a ping", ...: a ping without a reminder isn't one of them.
        if (reminderPing && reminderHours == 0) return Optional.of("reminderPing needs a reminder");
        // Discord keeps each launcher's own ping only when the form names no role.
        if (keepLauncherPings && roleId.isPresent()) return Optional.of("keepLauncherPings needs no roleId");
        return Optional.empty();
    }

    /** The Deals Board form's style choice, by its id ({@code posts} or {@code board}). */
    public static Optional<DealRepository.Style> dealsStyle(String id) {
        return Arrays.stream(DealRepository.Style.values()).filter(s -> s.id.equals(id)).findFirst();
    }

    /** Why the Deals Board form can't hold this ping cooldown; empty when it can. */
    public static Optional<String> dealsPingProblem(int pingEveryHours) {
        return DealRepository.Ping.CHOICES.contains(pingEveryHours) ? Optional.empty()
                : Optional.of("pingEveryHours must be one of " + DealRepository.Ping.CHOICES);
    }
}
