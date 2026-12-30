package org.bunnys.bunnynexus.commands.info;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.utils.data.DataObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AvatarDecorationTest {
    @Test void decorationsAreOptionalAndConfinedToCdnAssets() {
        assertEquals("https://cdn.discordapp.com/avatar-decoration-presets/a_test.png",
                AvatarDecoration.decorationUrl("a_test"));
        assertNull(AvatarDecoration.asset(DataObject.empty()));
        assertNull(AvatarDecoration.asset(DataObject.fromJson("{\"avatar_decoration_data\":null}")));
        for (String asset : List.of("a_123abc", "../escape", "fake?url=x")) {
            var data = DataObject.empty().put("avatar_decoration_data", DataObject.empty().put("asset", asset));
            assertEquals(asset.startsWith("a_") ? asset : null, AvatarDecoration.asset(data));
        }
    }

    @Test void decoratedCardHasOneLargeAttachmentAndThreeControls() {
        var user = mock(User.class);
        when(user.getId()).thenReturn("123");
        when(user.getAvatarId()).thenReturn("a_test");
        when(user.getEffectiveName()).thenReturn("Bunny");
        var layer = "https://cdn.discordapp.com/avatar-decoration-presets/a_test.png";
        var decorated = new AvatarDecoration.Preview(layer, new byte[]{1, 2}, "decorated.gif");
        try (var message = AvatarCommand.buildView(user, null, false, 512, decorated)) {
            var parts = ((Container) message.getComponents().getFirst()).getComponents();
            assertEquals(1, ((MediaGallery) parts.get(2)).getItems().size());
            assertEquals("decorated.gif", message.getAllDistinctFiles().iterator().next().getName());
            var buttons = ((ActionRow) parts.getLast()).getButtons();
            assertEquals(3, buttons.size());
            assertEquals(AvatarCommand.globalDownload(user), buttons.get(0).getUrl());
            assertEquals("Save Decorated", buttons.get(1).getLabel());
            assertEquals("avatar_decorated", buttons.get(1).getCustomId());
            assertEquals(layer, buttons.getLast().getUrl());
        }
    }

    @Test @EnabledIfSystemProperty(named = "avatar.render", matches = "true")
    void staticRendererKeepsAnOpenCenterAndTransparentCorners() throws Exception {
        var base = new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB);
        var overlay = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        overlay.setRGB(0,0,0xffff0000);
        var a = new ByteArrayOutputStream();
        var b = new ByteArrayOutputStream();
        ImageIO.write(base,"png",a);
        ImageIO.write(overlay,"png",b);
        var result = AvatarDecoration.render(a.toByteArray(),b.toByteArray(),"unused",64);
        var image = ImageIO.read(new ByteArrayInputStream(result.bytes()));
        assertEquals(0xffff0000,image.getRGB(0,0));
        assertEquals(0xff000000,image.getRGB(32,32));
        assertEquals(0,image.getRGB(63,63) >>> 24);
    }
}
