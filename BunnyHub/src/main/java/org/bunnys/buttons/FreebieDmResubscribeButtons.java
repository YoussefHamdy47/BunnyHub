package org.bunnys.buttons;

import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import org.bunnys.bunnynexus.botapi.RateLimiter;
import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieDmDelivery;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.cards.Card;
import org.bunnys.handler.router.buttons.BunnyButton;

/**
 * "Subscribe", left where Unsubscribe was pressed: {@code freebie_dmresub:<codes>}. It turns the clicker's own DMs back
 * on for those sections through the normal setup (the consent DM must arrive), then turns back into Unsubscribe.
 * Without sections it shows the {@code /free-games dms} picker instead; see {@link FreebieDmToggle}.
 */
@SuppressWarnings("unused") // Discovered reflectively by ButtonRouter.
public class FreebieDmResubscribeButtons extends BunnyButton {
    @Override public String getPrefix() { return FreebieDm.RESUBSCRIBE_PREFIX; }
    @Override public long cooldownMillis() { return ECONOMY_COOLDOWN; }

    @Override
    public void execute(BunnyHub client, ButtonInteractionEvent event, String[] args) {
        var system = FreebieSystem.current().orElse(null);
        if (system == null) {
            event.reply(Card.builder().text("Free-game alerts are not available right now.").build().message()).setEphemeral(true).queue();
            return;
        }
        event.deferEdit().complete();
        String userId = event.getUser().getId();
        var result = FreebieDmToggle.on(system.dms(), RateLimiter.shared(), userId, FreebieDm.codes(args),
                (data, ticket) -> FreebieDmDelivery.send(event.getJDA(), userId, data, ticket));
        FreebieDmToggle.respond(event.getHook(), event.getMessage(), result);
    }
}
