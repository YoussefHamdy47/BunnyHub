package org.bunnys.buttons;

import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.interactions.InteractionHook;
import org.bunnys.bunnynexus.botapi.RateLimiter;
import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieDmDelivery;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.settings.DmSettings;
import org.bunnys.handler.cards.Card;

import java.util.Optional;
import java.util.Set;

/**
 * What Unsubscribe and Subscribe in Discord do, apart from Discord: only ever the clicker's own DMs, under the same
 * per-person limits as the website (Subscribe a save; Unsubscribe is limited only while DMs are already off). The
 * pressed button changes only to what the bot recorded: Subscribe once DMs are off, Unsubscribe once they are on.
 */
public final class FreebieDmToggle {
    private FreebieDmToggle() {}

    /** The answer, the button to leave in place of the pressed one (none: it stays), or the section picker instead. */
    public record Result(String text, Optional<Button> swap, Optional<Card> picker) {}

    static final String LIMITED = "Too many tries in a short time. Try again in a minute.";
    static final String ALREADY_OFF = "DMs are already off.";
    static final String UNCLEAR = "**Discord gave no clear answer, so DMs are off.** Check your DMs.";
    static final String OFF_AGAIN = "DMs were turned off again meanwhile.";

    /**
     * Unsubscribe. Subscribe then offers the sections they had, or, when they were already off, those the message names
     * ({@code named}; none leads to the picker).
     */
    public static Result off(FreebieDmService dms, RateLimiter limiter, String userId, Set<FreebieSection> named) {
        // Turning DMs off is never refused for speed; only repeats while already off are limited.
        if (alreadyOff(dms, userId) && !limiter.take(RateLimiter.Limit.TURN_OFF, userId).allowed())
            return new Result(LIMITED, Optional.empty(), Optional.empty());
        Set<FreebieSection> had = dms.current(userId).orElse(Set.of());
        var off = dms.turnOff(userId);
        String text = !off.was() && off.stillSending() == 0 ? ALREADY_OFF : DmSettings.offText(off);
        return new Result(text, Optional.of(FreebieDm.subscribeButton(had.isEmpty() ? named : had)), Optional.empty());
    }

    /** False when the state can't be read: then turning off goes ahead. */
    private static boolean alreadyOff(FreebieDmService dms, String userId) {
        try { return dms.status(userId).state() == FreebieDmService.State.OFF; }
        catch (RuntimeException unread) { return false; }
    }

    /** Subscribe: the normal setup, so the consent DM must arrive. Nothing is sent when the limit refuses it. */
    public static Result on(FreebieDmService dms, RateLimiter limiter, String userId, Set<FreebieSection> sections,
                            FreebieDmDelivery.Consent consent) {
        if (!limiter.take(RateLimiter.Limit.USER_WRITE, userId).allowed()) return new Result(LIMITED, Optional.empty(), Optional.empty());
        var status = dms.status(userId);
        if (status.state() == FreebieDmService.State.ON)
            return new Result("Free-game DMs are already on for **" + FreebieDm.labels(status.sections()) + "**.",
                    Optional.of(FreebieDm.unsubscribeButton(status.sections())), Optional.empty());
        if (sections.isEmpty()) return new Result("", Optional.empty(), Optional.of(FreebieDm.pickerCard(userId, Optional.empty())));
        var answer = DmSettings.subscribe(dms, userId, status.version(), sections, consent);
        return switch (answer.outcome()) {
            case DONE -> {
                var now = dms.status(userId);
                yield now.state() == FreebieDmService.State.ON
                        ? new Result(answer.text(), Optional.of(FreebieDm.unsubscribeButton(now.sections())), Optional.empty())
                        : new Result(OFF_AGAIN, Optional.empty(), Optional.empty());
            }
            case DM_UNKNOWN -> new Result(UNCLEAR, Optional.empty(), Optional.empty());
            default -> new Result(answer.text(), Optional.empty(), Optional.empty());
        };
    }

    /**
     * Answers privately, then changes the pressed button. The answer never depends on the edit: a message that is gone,
     * too old or can't be edited keeps its old button, and what was done stays done.
     */
    static void respond(InteractionHook hook, Message message, Result result) {
        var reply = result.picker().map(Card::message).orElseGet(() -> Card.builder().text(result.text()).build().message());
        hook.sendMessage(reply).setEphemeral(true).queue(null, failure -> {});
        result.swap().ifPresent(button -> {
            try {
                hook.editOriginalComponents(FreebieDm.swapped(message.getComponentTree(), button))
                        .useComponentsV2(message.isUsingComponentsV2()).queue(null, failure -> {});
            } catch (RuntimeException failure) {
                // The answer above already says what happened.
            }
        });
    }
}
