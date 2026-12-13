package org.bunnys.modals;

import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.interactions.modals.ModalMapping;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.nintendo.SwitchNewsCards;
import org.bunnys.bunnynexus.nintendo.SwitchNewsSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.cards.Card;
import org.bunnys.handler.router.modals.BunnyModal;

/**
 * The owner's "Approve Switch news" form ({@code switch_news_form:<item>}): our title and label, confirmed or edited,
 * and the end date. On success the review card says what was posted; otherwise the reason is shown privately and the
 * item keeps waiting.
 */
@SuppressWarnings("unused") // Discovered reflectively by ModalRouter.
public class SwitchNewsModal extends BunnyModal {
    @Override public String getPrefix() { return SwitchNewsCards.MODAL; }
    @Override public boolean deferEditBeforeDispatch() { return true; }

    @Override
    public void execute(BunnyHub client, ModalInteractionEvent event, String[] ignored) {
        var system = FreebieSystem.current().orElse(null);
        String[] args = event.getModalId().split(":", 2);
        if (system == null || args.length != 2 || !system.config().isOwner(event.getUser().getId())
                || !system.config().isReviewChannel(event.getChannelId())) {
            reply(event, system == null ? FreebieSystem.unavailable() : "Only the bot owner can approve Switch news, in a review channel.");
            return;
        }
        var result = SwitchNewsSystem.approve(event.getUser().getId(), args[1], value(event, SwitchNewsCards.TITLE_FIELD),
                value(event, SwitchNewsCards.LABEL_FIELD), value(event, SwitchNewsCards.DATE_FIELD));
        if (result.card().isPresent() && event.getMessage() != null) event.getHook().editOriginal(result.card().get().edit()).queue();
        else reply(event, result.text());
    }

    private static void reply(ModalInteractionEvent event, String text) {
        event.getHook().sendMessage(Card.builder().text(text).build().message()).setEphemeral(true).queue();
    }

    private static String value(ModalInteractionEvent event, String field) {
        ModalMapping mapping = event.getValue(field);
        return mapping == null ? "" : mapping.getAsString();
    }
}
