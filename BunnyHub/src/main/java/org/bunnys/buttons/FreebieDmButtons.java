package org.bunnys.buttons;

import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import org.bunnys.bunnynexus.botapi.RateLimiter;
import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.cards.Card;
import org.bunnys.handler.router.buttons.BunnyButton;

/**
 * "Unsubscribe" on every game DM, the consent DM and the {@code /free-games dms} card: {@code freebie_dmunsub}, or
 * {@code freebie_dmunsub:<codes>} naming the message's sections. The id carries no user: it removes the clicker's own
 * subscription only, so it keeps working after restarts and cannot act for someone else. Once DMs are off the pressed
 * button turns into Subscribe ({@link FreebieDmResubscribeButtons}); see {@link FreebieDmToggle}.
 */
@SuppressWarnings("unused") // Discovered reflectively by ButtonRouter.
public class FreebieDmButtons extends BunnyButton {
    @Override public String getPrefix() { return FreebieDm.UNSUBSCRIBE_PREFIX; }
    @Override public long cooldownMillis() { return ECONOMY_COOLDOWN; }

    @Override
    public void execute(BunnyHub client, ButtonInteractionEvent event, String[] args) {
        var system = FreebieSystem.current().orElse(null);
        if (system == null) {
            event.reply(Card.builder().text("Free-game alerts are not available right now.").build().message()).setEphemeral(true).queue();
            return;
        }
        event.deferEdit().complete();
        var result = FreebieDmToggle.off(system.dms(), RateLimiter.shared(), event.getUser().getId(), FreebieDm.codes(args));
        FreebieDmToggle.respond(event.getHook(), event.getMessage(), result);
    }
}
