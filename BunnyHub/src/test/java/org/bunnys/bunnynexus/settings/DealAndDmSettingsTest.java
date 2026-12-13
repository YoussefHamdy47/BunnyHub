package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Section 7.4: the Deals Board and DM subscription rules, shared by Discord and later the Bot API. */
class DealAndDmSettingsTest {
    static final String GUILD = "100000000000000000", CHANNEL = "200000000000000000";

    final Guild guild = mock(Guild.class);
    final net.dv8tion.jda.api.entities.SelfMember self = mock(net.dv8tion.jda.api.entities.SelfMember.class);
    final TextChannel channel = mock(TextChannel.class);
    final DealSystem deals = mock(DealSystem.class);
    final DealRepository repository = mock(DealRepository.class);
    /** The admin, who can see, send and mention everywhere (the member checks have their own tests). */
    final Member admin = admin("42");

    static Member admin(String id) {
        Member m = mock(Member.class);
        when(m.getId()).thenReturn(id);
        when(m.hasPermission(any(GuildChannel.class), any(Permission.class))).thenReturn(true);
        when(m.hasPermission(any(Permission.class))).thenReturn(true);
        return m;
    }

    DealAndDmSettingsTest() {
        when(guild.getId()).thenReturn(GUILD);
        when(guild.getSelfMember()).thenReturn(self);
        when(channel.getId()).thenReturn(CHANNEL);
        when(channel.getAsMention()).thenReturn("<#" + CHANNEL + ">");
        when(deals.repository()).thenReturn(repository);
        when(deals.now()).thenReturn(Instant.parse("2026-12-01T12:00:00Z"));
        when(repository.setBoard(anyString(), anyString(), any(), any(), anyString(), any())).thenReturn(Optional.empty());
        when(repository.turnOff(anyString(), anyString(), any())).thenReturn(Optional.empty());
    }

    void canPost(boolean yes) {
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_SEND), eq(Permission.MESSAGE_EMBED_LINKS)))
                .thenReturn(yes);
    }

    @Test void theBoardUsesTheSameDestinationCheck() {
        canPost(false);
        var refused = DealBoardSettings.save(guild, channel, Optional.empty(), Set.of(), 24, DealRepository.Style.POSTS, admin, deals);
        assertEquals("⚠️ I need **View Channel**, **Send Messages** and **Embed Links** in <#" + CHANNEL + ">.", refused.notice());
        verify(repository, never()).setBoard(any(), any(), any(), any(), any(), any());
        var everyone = mock(Role.class);
        when(everyone.isPublicRole()).thenReturn(true);
        canPost(true);
        assertInstanceOf(SettingResult.Refused.class, DealBoardSettings.save(guild, channel, Optional.of(everyone), Set.of(), 24, DealRepository.Style.POSTS, admin, deals));
    }

    @Test void theBoardSavesEveryLauncherAsNoneAndPostsAtOnce() {
        canPost(true);
        var saved = DealBoardSettings.save(guild, channel, Optional.empty(), EnumSet.allOf(DealStore.class), 12, DealRepository.Style.BOARD, admin, deals);
        assertEquals(new SettingResult.Saved("Deals Board on in <#" + CHANNEL + ">. It appears there in a moment.", true), saved);
        verify(repository).setBoard(eq(GUILD), eq(CHANNEL), eq(new DealRepository.Ping(Optional.empty(), Set.of(), 12)), eq(DealRepository.Style.BOARD), eq("42"), any());
        verify(deals).boardChanged(GUILD);
    }

    @Test void turningTheBoardOff() {
        assertEquals("Deals Board turned off.", DealBoardSettings.turnOff(guild, "42", deals).text());
        verify(repository).turnOff(eq(GUILD), eq("42"), any());
    }

    @Test void theBoardAutoSetupNeedsManageRolesAndChannels() {
        var actor = mock(Member.class);
        assertEquals(new SettingResult.Refused("Creating the Deals Board needs **Manage Roles** and **Manage Channels**."),
                DealBoardSettings.autoSetup(guild, actor, deals));
    }

    @Test void dmSubscriptionsKeepTheirWording() {
        var dms = mock(FreebieDmService.class);
        Set<FreebieSection> sections = EnumSet.of(FreebieSection.PLAYSTATION);
        when(dms.subscribe(eq("7"), eq("v"), eq(sections), any())).thenReturn(FreebieDmService.Subscribed.SUBSCRIBED);
        var on = DmSettings.subscribe(dms, "7", "v", sections, (data, ticket) -> null);
        assertEquals(DmSettings.Outcome.DONE, on.outcome());
        assertTrue(on.text().startsWith("**Free-game DMs are on** for **"), on.text());
        for (var refusal : new FreebieDmService.Subscribed[]{FreebieDmService.Subscribed.FULL, FreebieDmService.Subscribed.DISABLED,
                FreebieDmService.Subscribed.BUSY, FreebieDmService.Subscribed.DM_CLOSED, FreebieDmService.Subscribed.NO_SHARED_SERVER,
                FreebieDmService.Subscribed.DM_UNKNOWN, FreebieDmService.Subscribed.CONFLICT}) {
            when(dms.subscribe(any(), any(), any(), any())).thenReturn(refusal);
            var r = DmSettings.subscribe(dms, "7", "v", sections, (data, ticket) -> null);
            assertNotEquals(DmSettings.Outcome.DONE, r.outcome(), refusal.name());
            assertEquals(DmSettings.text(refusal, sections), r.text());
        }
        when(dms.turnOff("7")).thenReturn(new FreebieDmService.Off(false, 0));
        assertTrue(DmSettings.unsubscribe(dms, "7").text().startsWith("Free-game DMs are off for you. If you just turned them on, that didn't finish"));
        when(dms.turnOff("7")).thenReturn(new FreebieDmService.Off(true, 1));
        assertEquals("DMs are off. One message already being sent may still arrive.", DmSettings.unsubscribe(dms, "7").text());
        when(dms.turnOff("7")).thenReturn(new FreebieDmService.Off(true, 0));
        assertTrue(DmSettings.unsubscribe(dms, "7").text().startsWith("Done. You won't get free-game DMs any more."));
    }
}
