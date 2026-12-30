package org.bunnys.buttons;

import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import org.bunnys.handler.BunnyHub;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import org.bunnys.handler.router.buttons.BunnyButton;

/** Resolve the current signed attachment URL when clicked, including on older posts. */
public final class AvatarDecoratedButton extends BunnyButton {
    @Override public String getPrefix() { return "avatar_decorated"; }

    @Override public void execute(BunnyHub client, ButtonInteractionEvent event, String[] args) {
        var message = event.getMessage();
        var image = message.getAttachments().stream()
                .filter(a -> a.getFileName().equals("decorated.gif") || a.getFileName().equals("decorated.png"))
                .map(a -> a.getUrl()).findFirst()
                .or(() -> message.getComponentTree().findAll(MediaGallery.class)
                        .stream().flatMap(g -> g.getItems().stream()).map(item -> item.getUrl())
                        .filter(url -> url.startsWith("https://cdn.discordapp.com/") || url.startsWith("https://media.discordapp.net/"))
                        .findFirst());
        if (image.isEmpty()) {
            event.reply("This preview is unavailable. Run /avatar again.").setEphemeral(true).queue();
            return;
        }
        event.reply("Open the full decorated file, then save it to your device.")
                .setComponents(ActionRow.of(Button.link(image.get(), "Open Decorated File")))
                .setEphemeral(true).queue();
    }
}
