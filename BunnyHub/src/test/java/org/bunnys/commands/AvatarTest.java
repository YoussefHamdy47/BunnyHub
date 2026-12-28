package org.bunnys.commands;

import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.utils.ImageProxy;
import org.bunnys.bunnynexus.commands.info.AvatarCommand;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import java.util.List;
import net.dv8tion.jda.api.components.section.Section;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AvatarTest {
    private User user() {
        var user = mock(User.class);
        when(user.getId()).thenReturn("123");
        when(user.getEffectiveName()).thenReturn("Bunny");
        when(user.getAvatarId()).thenReturn("a_avatar");
        when(user.getEffectiveAvatar()).thenReturn(new ImageProxy("https://cdn.discordapp.com/avatars/123/a_avatar.gif"));
        return user;
    }

    private Member withServerAvatar() {
        var member = mock(Member.class);
        var guild = mock(Guild.class);
        when(guild.getId()).thenReturn("9");
        when(member.getGuild()).thenReturn(guild);
        when(member.getEffectiveName()).thenReturn("Server Bunny");
        when(member.getAvatarId()).thenReturn("server");
        when(member.getAvatar()).thenReturn(new ImageProxy("https://cdn.discordapp.com/server.gif"));
        return member;
    }

    static Container card(MessageCreateData view) {
        assertTrue(view.isUsingComponentsV2());
        assertTrue(view.getEmbeds().isEmpty());
        assertEquals(1, view.getComponents().size());
        return assertInstanceOf(Container.class, view.getComponents().getFirst());
    }
    static List<String> texts(MessageCreateData view) {
        var parts = card(view).getComponents();
        if (parts.getFirst() instanceof Section section)
            return section.getContentComponents().stream().map(c -> ((TextDisplay) c).getContent()).toList();
        return parts.stream().filter(c -> c instanceof TextDisplay).map(c -> ((TextDisplay) c).getContent()).toList();
    }
    static String image(MessageCreateData view) {
        var parts = card(view).getComponents();
        var galleries = parts.stream().filter(MediaGallery.class::isInstance).map(MediaGallery.class::cast).toList();
        assertEquals(1, galleries.size());
        var items = galleries.getFirst().getItems();
        assertEquals(1, items.size(), "Never split the large avatar preview");
        return items.getFirst().getUrl();
    }
    static List<Button> buttons(MessageCreateData view) {
        if (card(view).getComponents().getFirst() instanceof Section header)
            return List.of(assertInstanceOf(Button.class, header.getAccessory()));
        return assertInstanceOf(ActionRow.class, card(view).getComponents().getLast()).getComponents()
                .stream().map(Button.class::cast).toList();
    }

    @Test void bothAvatarsAreLinkedAndPriorityPicksOneLargeImage() {
        try (var view = AvatarCommand.buildView(user(), withServerAvatar(), true, 4096)) {
            var texts = texts(view);
            assertEquals("### Server Bunny's Avatar", texts.get(0));
            assertTrue(texts.get(1).matches("\\[Server Avatar]\\(.+\\) \\| \\[Global Avatar]\\(.+\\)"), texts.get(1));
            assertTrue(image(view).contains("server.gif?size=4096"));
            assertEquals(2, texts.size(), "title and links only");
            var buttons = buttons(view);
            assertEquals(2, buttons.size());
            assertEquals("Download Global Avatar", buttons.get(1).getLabel());
            assertEquals("https://cdn.discordapp.com/avatars/123/a_avatar.gif?size=4096", buttons.get(1).getUrl());
            assertEquals("Download Server Avatar", buttons.get(0).getLabel());
            assertEquals("https://cdn.discordapp.com/guilds/9/users/123/avatars/server.png?size=4096", buttons.get(0).getUrl());
        }
        try (var globalFirst = AvatarCommand.buildView(user(), withServerAvatar(), false, 1024)) {
            assertTrue(image(globalFirst).contains("a_avatar.gif?size=1024"));
        }
    }

    @Test void globalOnlyHasLargePreviewAndHeaderDownload() {
        try (var view = AvatarCommand.buildView(user(), null, true, 2048)) {
            var texts = texts(view);
            assertEquals("### Bunny's Avatar", texts.get(0));
            assertTrue(texts.get(1).startsWith("[Global Avatar]("));
            assertEquals(2, texts.size());
            assertFalse(texts.get(1).contains("|"));
            assertTrue(image(view).contains("a_avatar.gif?size=2048"), "server priority falls back to global");
            var buttons = buttons(view);
            assertEquals(1, buttons.size());
            Button only = buttons.getFirst();
            assertEquals("Download Global Avatar", only.getLabel());
        }
    }

    @Test void downloadsAreGifWhenAnimatedAndLosslessPngOtherwise() {
        var animated = user();
        assertEquals("https://cdn.discordapp.com/avatars/123/a_avatar.gif?size=4096", AvatarCommand.globalDownload(animated));

        var still = user();
        when(still.getAvatarId()).thenReturn("abc");
        assertEquals("https://cdn.discordapp.com/avatars/123/abc.png?size=4096", AvatarCommand.globalDownload(still));

        assertEquals("https://cdn.discordapp.com/guilds/9/users/123/avatars/a_srv.gif?size=4096",
                AvatarCommand.serverDownload("9", "123", "a_srv"));
    }

    @Test void usersWithoutAnAvatarDownloadTheDefaultPng() {
        var plain = user();
        when(plain.getAvatarId()).thenReturn(null);
        when(plain.getDefaultAvatarId()).thenReturn("3");
        assertEquals("https://cdn.discordapp.com/embed/avatars/3.png", AvatarCommand.globalDownload(plain));
    }

    @Test void membersWithoutAServerAvatarGetOnlyTheGlobalOne() {
        try (var view = AvatarCommand.buildView(user(), mock(Member.class), true, 512)) {
            assertEquals(1, buttons(view).size());
        }
    }

    @Test void animatedServerPreviewUsesGifAtRequestedSize() {
        var member = withServerAvatar();
        when(member.getAvatarId()).thenReturn("a_server");
        try (var view = AvatarCommand.buildView(user(), member, true, 512)) {
            assertEquals("https://cdn.discordapp.com/guilds/9/users/123/avatars/a_server.gif?size=512", image(view));
        }
    }

    @Test void rejectsInvalidResolution() {
        assertThrows(IllegalArgumentException.class, () -> AvatarCommand.buildView(user(), null, false, 1000));
    }
}
