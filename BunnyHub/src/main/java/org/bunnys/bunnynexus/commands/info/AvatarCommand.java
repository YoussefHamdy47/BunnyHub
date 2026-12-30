package org.bunnys.bunnynexus.commands.info;

import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.handler.BunnyHub;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.components.mediagallery.MediaGalleryItem;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import org.bunnys.handler.commands.context.CommandContext;
import org.bunnys.handler.commands.context.UserContext;
import org.bunnys.utils.ErrorReporter;
import org.bunnys.utils.SystemEmbeds;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.section.Section;
import java.util.List;
import net.dv8tion.jda.api.utils.FileUpload;

/** One large avatar preview with original-resolution downloads. */
public final class AvatarCommand {
    public void execute(BunnyHub client, CommandContext context) {
        User user = context.getUserOptionOrSelf("user");
        Member member = context.getString("user") == null ? context.getMember() : context.getMemberOption("user");
        context.defer(context.getBool("ephemeral", context instanceof UserContext));
        if (member == null && context.isFromGuild() && !context.getGuild().isDetached()) {
            context.getGuild().retrieveMemberById(user.getId()).queue(
                    resolved -> respond(context, user, resolved),
                    failure -> respond(context, user, null));
        } else respond(context, user, member);
    }

    private static void respond(CommandContext context, User user, Member member) {
        // The user menu is about this server, so it leads with the server avatar; the slash command with the global one.
        boolean serverFirst = "Server".equalsIgnoreCase(context.getString("priority", context instanceof UserContext ? "Server" : "Global"));
        int size = context.getInt("size", 2048);
        boolean decorated = context.getBool("decorated", true);
        Thread.startVirtualThread(() -> send(context, user, member, serverFirst, size, decorated));
    }

    private static void send(CommandContext context, User user, Member member, boolean serverFirst, int size, boolean decorated) {
        var decoration = decorated ? AvatarDecoration.resolve(user, member, serverFirst, size) : null;
        try (var message = buildView(user, member, serverFirst, size, decoration)) {
            context.replyMessage(message);
        } catch (RuntimeException error) {
            String reference = ErrorReporter.report("avatar", null, error);
            context.replyTransient(SystemEmbeds.crashed(reference, context.transientRepliesVanish()));
        }
    }

    public static MessageCreateData buildView(User user, Member member, boolean serverFirst, int size) {
        return buildView(user, member, serverFirst, size, null);
    }

    static MessageCreateData buildView(User user, Member member, boolean serverFirst, int size,
                                       AvatarDecoration.Preview decorated) {
        if (size < 16 || size > 4096 || (size & (size - 1)) != 0)
            throw new IllegalArgumentException("Avatar resolution must be a power of two between 16 and 4096.");
        String global = user.getAvatarId() != null && user.getAvatarId().startsWith("a_")
                ? globalDownload(user).replace("?size=" + DOWNLOAD_SIZE, "?size=" + size)
                : user.getEffectiveAvatar().getUrl(size);
        boolean hasServer = member != null && member.getAvatarId() != null;
        String server = hasServer ? member.getAvatar().getUrl(size) : null;
        if (hasServer && member.getAvatarId().startsWith("a_"))
            server = serverDownload(member.getGuild().getId(), user.getId(), member.getAvatarId())
                    .replace("?size=" + DOWNLOAD_SIZE, "?size=" + size);
        String name = member == null ? user.getEffectiveName() : member.getEffectiveName();

        var heading = TextDisplay.of("### " + name + "'s Avatar");
        if (decorated != null) {
            boolean useServer = serverFirst && hasServer;
            String original = useServer ? serverDownload(member.getGuild().getId(), user.getId(), member.getAvatarId())
                    : globalDownload(user);
            String links = "[Global Avatar](" + global + ")" + (hasServer ? " | [Server Avatar](" + server + ")" : "");
            var image = MediaGalleryItem.fromFile(FileUpload.fromData(decorated.bytes(), decorated.name()));
            var buttons = ActionRow.of(Button.link(original, "Download Original"),
                    Button.secondary("avatar_decorated", "Save Decorated"),
                    Button.link(decorated.decorationUrl(), "Download Decoration"));
            var decoratedCard = Container.of(heading, TextDisplay.of(links), MediaGallery.of(image), buttons);
            return new MessageCreateBuilder().useComponentsV2(true).setComponents(decoratedCard)
                    .setAllowedMentions(List.of()).mentionRepliedUser(false).build();
        }
        var globalButton = Button.link(globalDownload(user), "Download Global Avatar");
        var preview = MediaGallery.of(MediaGalleryItem.fromUrl(serverFirst && server != null ? server : global));
        Container card;
        if (server == null) {
            var links = TextDisplay.of("[Global Avatar](" + global + ")");
            card = Container.of(Section.of(globalButton, heading, links), preview);
        } else {
            var serverButton = Button.link(serverDownload(member.getGuild().getId(), user.getId(), member.getAvatarId()),
                    "Download Server Avatar");
            String globalLink = "[Global Avatar](" + global + ")";
            String serverLink = "[Server Avatar](" + server + ")";
            card = Container.of(heading,
                    TextDisplay.of(serverFirst ? serverLink + " | " + globalLink : globalLink + " | " + serverLink),
                    preview,
                    serverFirst ? ActionRow.of(serverButton, globalButton) : ActionRow.of(globalButton, serverButton));
        }
        return new MessageCreateBuilder().useComponentsV2(true).setComponents(card)
                .setAllowedMentions(List.of()).mentionRepliedUser(false).build();
    }

    private static final String CDN = "https://cdn.discordapp.com/";
    /** Discord's largest size; the CDN serves the original when it is smaller. */
    private static final int DOWNLOAD_SIZE = 4096;

    /**
     * The global avatar as a file that opens everywhere: GIF when animated, lossless PNG otherwise, at full size.
     * Users without an avatar get Discord's default PNG (served at one fixed size).
     */
    public static String globalDownload(User user) {
        String hash = user.getAvatarId();
        if (hash == null) return CDN + "embed/avatars/" + user.getDefaultAvatarId() + ".png";
        return CDN + "avatars/" + user.getId() + "/" + file(hash);
    }

    /** The server avatar as a GIF or PNG, like {@link #globalDownload(User)}. */
    public static String serverDownload(String guildId, String userId, String hash) {
        return CDN + "guilds/" + guildId + "/users/" + userId + "/avatars/" + file(hash);
    }

    /** Animated hashes start with {@code a_}. */
    private static String file(String hash) {
        return hash + (hash.startsWith("a_") ? ".gif" : ".png") + "?size=" + DOWNLOAD_SIZE;
    }
}
