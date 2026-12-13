package org.bunnys.buttons;

import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.nintendo.SwitchNewsCards;
import org.bunnys.bunnynexus.nintendo.SwitchNewsSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.cards.Card;
import org.bunnys.handler.router.buttons.BunnyButton;
import org.bunnys.utils.AppDesign;

/**
 * Approve / Reject / Undo on a Switch news card in a review channel ({@code switch_news:<action>:<item>}). Owners only,
 * inside a review channel. Approve opens the form where the owner confirms or edits our title.
 */
@SuppressWarnings("unused") // Discovered reflectively by ButtonRouter.
public class SwitchNewsButtons extends BunnyButton {
    @Override public String getPrefix() { return SwitchNewsCards.BUTTON; }
    @Override public long cooldownMillis() { return ECONOMY_COOLDOWN; }

    @Override
    public void execute(BunnyHub client, ButtonInteractionEvent event, String[] ignored) {
        var system = FreebieSystem.current().orElse(null);
        if (system == null) { deny(event, FreebieSystem.unavailable()); return; }
        if (!system.config().isOwner(event.getUser().getId()) || !system.config().isReviewChannel(event.getChannelId())) {
            deny(event, "Only the bot owner can review Switch news.");
            return;
        }
        String[] args = event.getComponentId().split(":", 3);
        if (args.length != 3 || !args[2].matches("[0-9a-f]{16}")) { deny(event, "This control is malformed."); return; }
        String actor = event.getUser().getId();
        switch (args[1]) {
            case "approve" -> {
                var form = SwitchNewsSystem.approveForm(args[2]);
                if (form.isPresent()) event.replyModal(form.get()).queue();
                else deny(event, SwitchNewsSystem.running() ? "This item was already decided or has expired." : SwitchNewsSystem.off());
            }
            case "reject" -> finish(event, SwitchNewsSystem.reject(actor, args[2]));
            case "undo" -> {
                event.deferEdit().queue();
                var result = SwitchNewsSystem.undo(actor, args[2]);
                if (result.card().isPresent()) event.getHook().editOriginal(result.card().get().edit()).queue();
                else event.getHook().sendMessage(Card.builder().text(result.text()).build().message()).setEphemeral(true).queue();
            }
            default -> deny(event, "This control is malformed.");
        }
    }

    private static void finish(ButtonInteractionEvent event, SwitchNewsSystem.Result result) {
        if (result.card().isPresent()) event.editMessage(result.card().get().edit()).queue();
        else deny(event, result.text());
    }

    private static void deny(ButtonInteractionEvent event, String message) {
        event.reply(Card.builder().text("> " + AppDesign.Emojis.ERROR + " " + message).build().message()).setEphemeral(true).queue();
    }
}
