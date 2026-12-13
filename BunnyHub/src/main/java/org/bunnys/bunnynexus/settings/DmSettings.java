package org.bunnys.bunnynexus.settings;

import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieDmDelivery;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.handler.commands.CommandLinks;

import java.util.Set;

/**
 * Personal free-game DM alerts (docs/WEBSITE_DESIGN.md section 7.4). The rules themselves (at least one section, DMs
 * enabled, capacity, one setup at a time, the consent DM must arrive) live in {@link FreebieDmService}; this turns its
 * answers into the wording Discord shows and the outcome the website acts on.
 */
public final class DmSettings {
    private DmSettings() {}

    /** Everything but {@code DONE} and {@code CONFLICT} is a refusal with that reason; {@link #reason} is its contract name. */
    public enum Outcome {
        DONE, CONFLICT, FULL, DISABLED, PENDING, DM_CLOSED, NO_SHARED_SERVER, DM_UNKNOWN;

        public String reason() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    public record Answer(Outcome outcome, String text) {}

    public record TurnedOff(String text, int stillSending) {}

    public static final String TEST_SENT = "Test DM sent. Check your DMs from BunnyNexus.";
    static final String TEST_STOPPED = "DMs were turned off first, so the test wasn't sent.";
    static final String CHANGED = "Your DMs were changed somewhere else meanwhile, so nothing was changed here.";
    static final String CLOSED = "Discord says your DMs are closed for BunnyNexus.";
    static final String NO_SERVER = "You share no server with BunnyNexus, so Discord doesn't let it DM you.";
    static final String UNKNOWN = "Discord gave no clear answer. Check your Discord DMs.";

    /** Subscribes or changes the sections; {@code consent} sends the confirmation DM and says what Discord answered. */
    public static Answer subscribe(FreebieDmService dms, String userId, String version, Set<FreebieSection> sections, FreebieDmDelivery.Consent consent) {
        return answer(dms.subscribe(userId, version, sections, consent), sections);
    }

    /** As above, with the extra alerts ({@code null} keeps the ones already chosen). */
    public static Answer subscribe(FreebieDmService dms, String userId, String version, Set<FreebieSection> sections,
                                   Set<org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra> extras, FreebieDmDelivery.Consent consent) {
        var answer = answer(dms.subscribe(userId, version, sections, extras, consent), sections);
        if (sections.isEmpty() && extras != null && !extras.isEmpty() && answer.outcome() == Outcome.DONE)
            return new Answer(Outcome.DONE, "**Saved.** Your DMs now cover **" + FreebieDm.extraLabels(extras) + "**.");
        return answer;
    }

    public static Answer answer(FreebieDmService.Subscribed result, Set<FreebieSection> sections) {
        return new Answer(switch (result) {
            case SUBSCRIBED, EDITED -> Outcome.DONE;
            case CONFLICT -> Outcome.CONFLICT;
            case FULL -> Outcome.FULL;
            case DISABLED -> Outcome.DISABLED;
            case BUSY -> Outcome.PENDING;
            case DM_CLOSED -> Outcome.DM_CLOSED;
            case NO_SHARED_SERVER -> Outcome.NO_SHARED_SERVER;
            case DM_UNKNOWN -> Outcome.DM_UNKNOWN;
        }, text(result, sections));
    }

    /** What each outcome says. */
    public static String text(FreebieDmService.Subscribed result, Set<FreebieSection> sections) {
        return switch (result) {
            case SUBSCRIBED -> "**Free-game DMs are on** for **" + FreebieDm.labels(sections) + "**. Check your DMs for the confirmation.";
            case EDITED -> "**Saved.** Your free-game DMs now cover **" + FreebieDm.labels(sections) + "**.";
            case FULL -> "Free-game DMs are full right now. Try again later, or follow a server's free-games channel instead.";
            case DISABLED -> "Personal DM alerts are turned off right now.";
            case BUSY -> "Your subscription is still being set up. Try again in a minute.";
            case DM_CLOSED -> "**I couldn't DM you, so nothing was saved.** Allow **direct messages from server members** "
                    + CommandLinks.render("(Privacy Settings for a server we share), then run `/free-games dms` again.");
            case NO_SHARED_SERVER -> "**I couldn't DM you, so nothing was saved.** We share no server. "
                    + CommandLinks.render("Join a server with BunnyNexus, then run `/free-games dms` again.");
            case DM_UNKNOWN -> "**Discord gave no clear answer, so DMs are off.** Check your Discord DMs. "
                    + CommandLinks.render("To try again, run `/free-games dms`.");
            case CONFLICT -> CHANGED + " " + CommandLinks.render("Run `/free-games dms` to see them.");
        };
    }

    static Answer tested(FreebieDmDelivery.Delivery delivery) {
        return switch (delivery) {
            case SENT -> new Answer(Outcome.DONE, TEST_SENT);
            case STOPPED -> new Answer(Outcome.CONFLICT, TEST_STOPPED);
            case DISABLED -> answer(FreebieDmService.Subscribed.DISABLED, Set.of());
            case CLOSED -> new Answer(Outcome.DM_CLOSED, CLOSED);
            case NO_SHARED_SERVER -> new Answer(Outcome.NO_SHARED_SERVER, NO_SERVER);
            case UNKNOWN -> new Answer(Outcome.DM_UNKNOWN, UNKNOWN);
        };
    }

    /** Turns the user's own DMs off; only ever their own subscription. */
    public static TurnedOff unsubscribe(FreebieDmService dms, String userId) {
        var off = dms.turnOff(userId);
        return new TurnedOff(offText(off), off.stillSending());
    }

    /** What Turn Off says. */
    public static String offText(FreebieDmService.Off off) {
        return off.stillSending() > 0 ? "DMs are off. " + (off.stillSending() == 1 ? "One message" : off.stillSending() + " messages")
                + " already being sent may still arrive."
                : off.was() ? CommandLinks.render("Done. You won't get free-game DMs any more. `/free-games dms` turns them back on.")
                : CommandLinks.render("Free-game DMs are off for you. If you just turned them on, that didn't finish: try again with `/free-games dms`.");
    }
}
