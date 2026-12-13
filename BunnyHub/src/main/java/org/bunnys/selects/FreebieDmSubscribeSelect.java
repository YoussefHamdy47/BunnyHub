package org.bunnys.selects;

import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.router.selects.BunnySelect;

/**
 * The section picker from {@code /free-games dms}: {@code freebie_dmsub:<userId>}. Only that user may use it.
 * Picking saves nothing: it turns the picker into a confirm step, and {@code FreebieDmConfirmButtons} does the
 * consent DM and the save.
 */
@SuppressWarnings("unused") // Discovered reflectively by SelectRouter.
public class FreebieDmSubscribeSelect extends BunnySelect {
    @Override public String getPrefix() { return FreebieDm.PICKER_PREFIX; }

    @Override
    public void execute(BunnyHub client, StringSelectInteractionEvent event, String[] args) {
        var system = FreebieSystem.current().orElse(null);
        String picked = String.join("", event.getValues());
        var sections = FreebieSection.decode(picked);
        var extras = org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra.decode(picked);
        if (system == null || args.length != 2 || !args[1].equals(event.getUser().getId()) || (sections.isEmpty() && extras.isEmpty())) {
            event.reply(org.bunnys.handler.cards.Card.builder().text(org.bunnys.handler.commands.CommandLinks.render("Use `/free-games dms` to choose your own free-game DMs.")).build().message())
                    .setEphemeral(true).queue();
            return;
        }
        event.deferEdit().queue();
        var status = system.dms().status(event.getUser().getId());
        event.getHook().editOriginal(FreebieDm.confirmCard(event.getUser().getId(), sections, extras, status.subscribed().isPresent(), status.version()).edit()).queue();
    }

    public static String reply(FreebieDmService.Subscribed result, java.util.Set<FreebieSection> sections) {
        return org.bunnys.bunnynexus.settings.DmSettings.text(result, sections);
    }
}
