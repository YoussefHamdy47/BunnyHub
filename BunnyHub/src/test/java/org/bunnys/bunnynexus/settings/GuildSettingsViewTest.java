package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.SelfMember;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Section 5.4 and 7.5: the server page's settings, read with the shared rules, and its version {@code v}. */
class GuildSettingsViewTest {
    static final String GUILD = "100000000000000001", CH = "200000000000000001", ROLE = "400000000000000001";

    @Test void sectionsShowEveryLauncherAndTheSharedChannelAndPing() {
        var saved = List.of(new Subscription(GUILD, CH, FreebieStore.EPIC, Optional.of(ROLE), 6, true),
                new Subscription(GUILD, CH, FreebieStore.STEAM, Optional.of(ROLE), 6, true));
        var view = GuildSettingsView.of(GUILD, saved, Optional.empty(), Optional.empty(), List.of(), List.of());
        var major = view.sections().getFirst();
        assertEquals(FreebieSection.MAJOR_PC, major.section());
        assertTrue(major.on());
        assertEquals(Optional.of(CH), major.channelId());
        assertEquals(Optional.of(ROLE), major.roleId());
        assertEquals(6, major.reminderHours());
        assertTrue(major.reminderPing());
        assertEquals(FreebieSection.MAJOR_PC.stores().size(), major.launchers().size(), "off launchers are listed too");
        assertFalse(major.launchers().stream().filter(l -> l.store() == FreebieStore.GOG).findFirst().orElseThrow().on());
        assertFalse(view.sections().get(2).on(), "console is off");
    }

    @Test void theVersionChangesWithAnySavedSettingAndOnlyThen() {
        var a = List.of(new Subscription(GUILD, CH, FreebieStore.EPIC, Optional.empty()));
        String v = GuildSettingsView.of(GUILD, a, Optional.empty(), Optional.empty(), List.of(), List.of()).version();
        assertTrue(v.matches("[0-9a-f]{32}"));
        assertEquals(v, GuildSettingsView.of(GUILD, a, Optional.empty(), Optional.empty(),
                List.of(new GuildSettingsView.Channel(CH, "x", false, Optional.empty())), List.of()).version(), "channels and roles aren't settings");
        var withRole = List.of(new Subscription(GUILD, CH, FreebieStore.EPIC, Optional.of(ROLE)));
        assertNotEquals(v, GuildSettingsView.of(GUILD, withRole, Optional.empty(), Optional.empty(), List.of(), List.of()).version());
        assertNotEquals(v, GuildSettingsView.of(GUILD, a, Optional.of(new GuildSettingsView.Picker(CH, "5")), Optional.empty(), List.of(), List.of()).version());
        assertNotEquals(v, GuildSettingsView.of(GUILD, a, Optional.empty(), Optional.of(new GuildSettingsView.DealsBoard(true, CH,
                DealRepository.Style.BOARD, Optional.empty(), Set.of(), 24)), List.of(), List.of()).version());
        var reversed = new ArrayList<>(List.of(new Subscription(GUILD, CH, FreebieStore.EPIC, Optional.empty()), new Subscription(GUILD, CH, FreebieStore.STEAM, Optional.empty())));
        String one = GuildSettingsView.of(GUILD, reversed, Optional.empty(), Optional.empty(), List.of(), List.of()).version();
        Collections.reverse(reversed);
        assertEquals(one, GuildSettingsView.of(GUILD, reversed, Optional.empty(), Optional.empty(), List.of(), List.of()).version(), "order doesn't matter");
    }

    @Test void channelsAndRolesCarryTheSharedReasonsInPlainText() {
        Guild guild = mock(Guild.class);
        SelfMember self = mock(SelfMember.class);
        when(guild.getId()).thenReturn(GUILD);
        when(guild.getSelfMember()).thenReturn(self);
        TextChannel open = mock(TextChannel.class), closed = mock(TextChannel.class);
        for (var c : List.of(open, closed)) when(c.getType()).thenReturn(ChannelType.TEXT);
        when(open.getId()).thenReturn(CH); when(open.getName()).thenReturn("free-games");
        when(closed.getId()).thenReturn("200000000000000002"); when(closed.getName()).thenReturn("staff");
        when(closed.getAsMention()).thenReturn("<#200000000000000002>");
        when(guild.getGuildChannelById("200000000000000002")).thenReturn(closed);
        when(self.hasPermission(eq(open), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_SEND), eq(Permission.MESSAGE_EMBED_LINKS))).thenReturn(true);
        doReturn(List.of(open, closed)).when(guild).getChannels();
        var channels = GuildSettingsView.channels(guild, null);
        assertEquals(Optional.empty(), channels.get(0).problem());
        assertEquals(Optional.of("I need View Channel, Send Messages and Embed Links in #staff."), channels.get(1).problem());

        Role everyone = mock(Role.class), managed = mock(Role.class), quiet = mock(Role.class);
        when(everyone.isPublicRole()).thenReturn(true);
        when(managed.isManaged()).thenReturn(true);
        when(quiet.getId()).thenReturn(ROLE); when(quiet.getName()).thenReturn("Quiet"); when(quiet.getGuild()).thenReturn(guild);
        when(quiet.getAsMention()).thenReturn("<@&" + ROLE + ">");
        when(guild.getRoleById(ROLE)).thenReturn(quiet);
        when(guild.getRoles()).thenReturn(List.of(everyone, managed, quiet));
        when(guild.getPublicRole()).thenReturn(everyone);
        var roles = GuildSettingsView.roles(guild, null);
        assertEquals(1, roles.size(), "@everyone and managed roles are left out");
        assertEquals(Optional.of("@Quiet can't be pinged by me. Make it mentionable in Server Settings → Roles."), roles.getFirst().problem());
        when(self.hasPermission(Permission.MESSAGE_MENTION_EVERYONE)).thenReturn(true);
        assertEquals(Optional.empty(), GuildSettingsView.roles(guild, null).getFirst().problem(), "the bot may mention everyone");
        verify(self, never()).hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_MENTION_EVERYONE));
    }
    /** Audit finding 1: the page lists only channels the person can see, and says why they can't use one or a role. */
    @Test void thePageShowsOnlyWhatThePersonCanSeeAndUse() {
        Guild guild = mock(Guild.class);
        SelfMember self = mock(SelfMember.class);
        when(guild.getId()).thenReturn(GUILD);
        when(guild.getSelfMember()).thenReturn(self);
        TextChannel open = mock(TextChannel.class), readOnly = mock(TextChannel.class), hidden = mock(TextChannel.class);
        String[] ids = {CH, "200000000000000002", "200000000000000003"};
        String[] names = {"free-games", "announcements", "mods-only"};
        var all = List.of(open, readOnly, hidden);
        for (int i = 0; i < 3; i++) {
            var c = all.get(i);
            when(c.getType()).thenReturn(ChannelType.TEXT); when(c.getId()).thenReturn(ids[i]); when(c.getName()).thenReturn(names[i]);
            when(c.getAsMention()).thenReturn("<#" + ids[i] + ">");
            when(guild.getGuildChannelById(ids[i])).thenReturn(c);
            when(self.hasPermission(eq(c), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_SEND), eq(Permission.MESSAGE_EMBED_LINKS))).thenReturn(true);
        }
        doReturn(all).when(guild).getChannels();
        Member viewer = mock(Member.class);
        when(viewer.hasPermission(open, Permission.VIEW_CHANNEL)).thenReturn(true);
        when(viewer.hasPermission(open, Permission.MESSAGE_SEND)).thenReturn(true);
        when(viewer.hasPermission(readOnly, Permission.VIEW_CHANNEL)).thenReturn(true);
        var channels = GuildSettingsView.channels(guild, viewer);
        assertEquals(List.of("free-games", "announcements"), channels.stream().map(GuildSettingsView.Channel::name).toList(), "#mods-only is not listed");
        assertEquals(Optional.empty(), channels.get(0).problem());
        assertEquals(Optional.of("You need Send Messages in #announcements yourself to choose it."), channels.get(1).problem());

        Role quiet = mock(Role.class);
        when(quiet.getId()).thenReturn(ROLE); when(quiet.getName()).thenReturn("Quiet"); when(quiet.getGuild()).thenReturn(guild);
        when(quiet.getAsMention()).thenReturn("<@&" + ROLE + ">");
        when(guild.getRoleById(ROLE)).thenReturn(quiet);
        when(guild.getRoles()).thenReturn(List.of(quiet));
        when(self.hasPermission(Permission.MESSAGE_MENTION_EVERYONE)).thenReturn(true);
        assertEquals(Optional.of("You can't ping @Quiet yourself, so you can't make it a ping role. Pick a role you can mention."),
                GuildSettingsView.roles(guild, viewer).getFirst().problem(), "the bot could ping it; the person couldn't");
        when(viewer.hasPermission(Permission.MESSAGE_MENTION_EVERYONE)).thenReturn(true);
        assertEquals(Optional.empty(), GuildSettingsView.roles(guild, viewer).getFirst().problem());
    }
}
