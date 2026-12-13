package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.SaveResult;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Section 7.4: the shared free-game settings rules, with the exact wording the dashboard has always shown. */
class GuildFreebieSettingsTest {
    static final String GUILD = "100000000000000000", CHANNEL = "200000000000000000", ROLE = "300000000000000000", ACTOR = "42";

    final Guild guild = mock(Guild.class);
    final net.dv8tion.jda.api.entities.SelfMember self = mock(net.dv8tion.jda.api.entities.SelfMember.class);
    final Member admin = DealAndDmSettingsTest.admin(ACTOR);
    final TextChannel channel = mock(TextChannel.class);
    final Role role = mock(Role.class);
    final FreebieSubscriptions subscriptions = mock(FreebieSubscriptions.class);

    @BeforeEach void setUp() {
        when(guild.getId()).thenReturn(GUILD);
        when(guild.getSelfMember()).thenReturn(self);
        when(channel.getId()).thenReturn(CHANNEL);
        when(channel.getAsMention()).thenReturn("<#" + CHANNEL + ">");
        when(role.getId()).thenReturn(ROLE);
        when(role.getAsMention()).thenReturn("<@&" + ROLE + ">");
        when(role.getGuild()).thenReturn(guild);
        when(role.isMentionable()).thenReturn(true);
        canPost(true);
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_HISTORY))).thenReturn(true);
        when(subscriptions.setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any()))
                .thenReturn(SaveResult.CREATED);
    }

    void canPost(boolean yes) {
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_SEND), eq(Permission.MESSAGE_EMBED_LINKS)))
                .thenReturn(yes);
    }

    // ---- who ----

    @Test void manageNeedsManageServerInThatServer() {
        var member = mock(Member.class);
        when(member.hasPermission(Permission.MANAGE_SERVER)).thenReturn(true);
        assertTrue(GuildFreebieSettings.canManage(guild, member, GUILD));
        assertFalse(GuildFreebieSettings.canManage(guild, member, "999999999999999999"), "a control from another server");
        assertFalse(GuildFreebieSettings.canManage(null, member, GUILD));
        assertFalse(GuildFreebieSettings.canManage(guild, null, GUILD));
        when(member.hasPermission(Permission.MANAGE_SERVER)).thenReturn(false);
        assertFalse(GuildFreebieSettings.canManage(guild, member, GUILD));
    }

    // ---- where ----

    @Test void destinationRules() {
        assertEquals(Optional.empty(), GuildFreebieSettings.destinationProblem(guild, channel, Optional.of(role)));
        assertEquals(Optional.of("Pick a text or announcement channel in this server."), GuildFreebieSettings.destinationProblem(guild, null, Optional.empty()));
        canPost(false);
        assertEquals(Optional.of("I need **View Channel**, **Send Messages** and **Embed Links** in <#" + CHANNEL + ">."),
                GuildFreebieSettings.destinationProblem(guild, channel, Optional.empty()));
        canPost(true);
        when(role.isPublicRole()).thenReturn(true);
        assertEquals(Optional.of("Pick a specific role; @everyone pings are not allowed."), GuildFreebieSettings.destinationProblem(guild, channel, Optional.of(role)));
        when(role.isPublicRole()).thenReturn(false);
        var other = mock(Guild.class);
        when(other.getId()).thenReturn("555555555555555555");
        when(role.getGuild()).thenReturn(other);
        assertTrue(GuildFreebieSettings.destinationProblem(guild, channel, Optional.of(role)).isPresent(), "a role from another server");
        when(role.getGuild()).thenReturn(guild);
        when(role.isMentionable()).thenReturn(false);
        assertEquals(Optional.of("<@&" + ROLE + "> can't be pinged by me. Make it mentionable in Server Settings → Roles."),
                GuildFreebieSettings.destinationProblem(guild, channel, Optional.of(role)));
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_MENTION_EVERYONE))).thenReturn(true);
        assertEquals(Optional.empty(), GuildFreebieSettings.destinationProblem(guild, channel, Optional.of(role)), "mention everyone covers it");
    }

    // ---- a section ----

    GuildFreebieSettings.SectionResult save(Set<FreebieStore> stores, StandardGuildMessageChannel where, Optional<Role> ping, Integer reminder, Boolean reminderPing) {
        return GuildFreebieSettings.saveSection(guild, FreebieSection.MAJOR_PC, where, ping, stores, false, reminder, reminderPing, admin, subscriptions);
    }

    @Test void aSectionSavesWithTheDashboardsWording() {
        var r = save(EnumSet.of(FreebieStore.EPIC, FreebieStore.STEAM, FreebieStore.ANDROID), channel, Optional.of(role), 6, true);
        assertEquals("✅ **Major PC launchers** now posts Epic Games Store, Steam in <#" + CHANNEL + ">, pinging <@&" + ROLE
                + ">. Reminder 6 hours before a game ends, with a ping.", r.result().notice());
        assertEquals(Optional.of(CHANNEL), r.channelId());
        assertEquals(EnumSet.of(FreebieStore.EPIC, FreebieStore.STEAM), r.stores(), "launchers of other sections are ignored");
        verify(subscriptions).setSection(eq(GUILD), eq(FreebieSection.MAJOR_PC), eq(CHANNEL), eq(EnumSet.of(FreebieStore.EPIC, FreebieStore.STEAM)),
                eq(Optional.of(ROLE)), eq(false), eq(6), eq(true), eq(ACTOR), any());
    }

    @Test void noLaunchersTurnsTheSectionOff() {
        when(subscriptions.clearSection(GUILD, FreebieSection.MAJOR_PC)).thenReturn(0L);
        assertEquals("ℹ️ **Major PC launchers** was already off.", save(Set.of(), channel, Optional.empty(), null, null).result().notice());
        when(subscriptions.clearSection(GUILD, FreebieSection.MAJOR_PC)).thenReturn(2L);
        var off = save(Set.of(FreebieStore.ANDROID), null, Optional.empty(), null, null);
        assertEquals("✅ **Major PC launchers** is now off. Anything already being sent may still arrive.", off.result().notice());
        assertTrue(off.channelId().isEmpty());
    }

    @Test void refusalsSaveNothing() {
        assertEquals("⚠️ Pick a channel for **Major PC launchers**, or untick every launcher to turn it off.",
                save(EnumSet.of(FreebieStore.EPIC), null, Optional.empty(), null, null).result().notice());
        canPost(false);
        assertInstanceOf(SettingResult.Refused.class, save(EnumSet.of(FreebieStore.EPIC), channel, Optional.empty(), null, null).result());
        canPost(true);
        when(subscriptions.setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any()))
                .thenReturn(SaveResult.LIMIT_REACHED);
        assertEquals("⚠️ This server already uses 5 alert channels. Put this section in one of those, or turn another section off first.",
                save(EnumSet.of(FreebieStore.EPIC), channel, Optional.empty(), null, null).result().notice());
        verify(subscriptions, never()).clearSection(any(), any());
    }

    @Test void missingHistoryIsAWarningNotARefusal() {
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_HISTORY))).thenReturn(false);
        var r = save(EnumSet.of(FreebieStore.EPIC), channel, Optional.empty(), null, null).result();
        assertInstanceOf(SettingResult.Saved.class, r);
        assertTrue(r.notice().endsWith("\n⚠️ Please also give me **Read Message History** there, so retries can never double-post."), r.notice());
        assertTrue(r.notice().contains(" without a ping."));
    }

    // ---- launcher pings ----

    @Test void aLauncherPingIsCheckedAgainstEveryChannelPostingIt() {
        when(subscriptions.forGuild(GUILD)).thenReturn(List.of(new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.empty())));
        when(guild.getChannelById(StandardGuildMessageChannel.class, CHANNEL)).thenReturn(channel);
        when(subscriptions.setStoreRole(eq(GUILD), eq(FreebieStore.EPIC), any(), eq(ACTOR), any())).thenReturn(1L);
        assertEquals("**Epic Games Store** now pings <@&" + ROLE + ">.",
                GuildFreebieSettings.setLauncherPing(guild, FreebieStore.EPIC, Optional.of(role), admin, subscriptions).text());
        when(role.isPublicRole()).thenReturn(true);
        var refused = GuildFreebieSettings.setLauncherPing(guild, FreebieStore.EPIC, Optional.of(role), admin, subscriptions);
        assertEquals(new SettingResult.Refused("Pick a specific role; @everyone pings are not allowed."), refused);
        verify(subscriptions, times(1)).setStoreRole(any(), any(), any(), any(), any());
        when(subscriptions.setStoreRole(any(), any(), any(), any(), any())).thenReturn(0L);
        assertEquals(new SettingResult.Saved("**Epic Games Store** isn't on any more, so there was nothing to change.", false),
                GuildFreebieSettings.setLauncherPing(guild, FreebieStore.EPIC, Optional.empty(), admin, subscriptions));
    }

    // ---- role picker ----

    @Test void theRolePickerNeedsManageRolesAndAnOfferableRole() {
        var actor = mock(Member.class);
        assertEquals("⚠️ Posting a role picker needs **Manage Roles**.",
                GuildFreebieSettings.postRolePicker(guild, actor, channel, subscriptions).notice());
        when(actor.hasPermission(Permission.MANAGE_ROLES)).thenReturn(true);
        assertEquals("⚠️ Pick a text or announcement channel in this server.", GuildFreebieSettings.postRolePicker(guild, actor, channel, subscriptions).notice(),
                "a channel the admin can't see is refused as if it didn't exist");
        when(actor.hasPermission(any(net.dv8tion.jda.api.entities.channel.middleman.GuildChannel.class), eq(Permission.VIEW_CHANNEL))).thenReturn(true);
        assertTrue(GuildFreebieSettings.postRolePicker(guild, actor, channel, subscriptions).notice().startsWith("⚠️ You need **Send Messages** in "));
        when(actor.hasPermission(any(net.dv8tion.jda.api.entities.channel.middleman.GuildChannel.class), eq(Permission.MESSAGE_SEND))).thenReturn(true);
        when(subscriptions.forGuild(GUILD)).thenReturn(List.of());
        assertTrue(GuildFreebieSettings.postRolePicker(guild, actor, channel, subscriptions).notice()
                .startsWith("⚠️ No section pings a role members can safely pick."));
        verify(channel, never()).sendMessage(any(net.dv8tion.jda.api.utils.messages.MessageCreateData.class));
    }

    // ---- results ----

    @Test void noticesRoundTripExactly() {
        for (String notice : List.of("✅ Auto-setup done. Alerts post in <#1>.", "⚠️ Pick at least one section.", "ℹ️ **X** was already off.",
                "✅ Done.\n⚠️ Not saved:\n• Epic: channel limit reached"))
            assertEquals(notice, SettingResult.fromNotice(notice).notice(), notice);
        assertEquals(new SettingResult.Refused("Pick at least one section."), SettingResult.fromNotice("⚠️ Pick at least one section."));
    }
}
