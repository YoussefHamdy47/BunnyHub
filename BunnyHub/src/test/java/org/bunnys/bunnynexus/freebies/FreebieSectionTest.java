package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class FreebieSectionTest {
    static final String MAIN = "1187559385359200316", OTHER = "1187559385359200317", OWNER = "333644367539470337";

    @Test void everyLauncherHasOneSectionAndMajorsArePriority() {
        assertEquals(List.of(FreebieStore.EPIC, FreebieStore.STEAM, FreebieStore.GOG, FreebieStore.UBISOFT, FreebieStore.EA,
                FreebieStore.BATTLENET), FreebieSection.MAJOR_PC.stores());
        assertEquals(List.of(FreebieStore.ITCHIO, FreebieStore.DRM_FREE, FreebieStore.OTHER), FreebieSection.OTHER_PC.stores());
        int covered = 0;
        for (var section : FreebieSection.values()) {
            covered += section.stores().size();
            assertEquals(section.priority(), section == FreebieSection.MAJOR_PC);
            assertEquals(section, FreebieSection.byCode(String.valueOf(section.code())).orElseThrow());
        }
        assertEquals(Arrays.stream(FreebieStore.values()).filter(FreebieStore::offered).count(), covered, "every offered store is in one section");
        assertTrue(FreebieStore.CONSOLE_ITEMS.retired());
        assertFalse(FreebieStore.CONSOLE_ITEMS.offered());
    }

    /**
     * Release check 2026-12: Nintendo Life stays off (NINTENDO_LIFE_ENABLED isn't set in tests or production), so the
     * Switch news choice, which only that source fills, is not offered: a server ticking it would get nothing.
     */
    @Test void switchNewsIsNotOfferedWhileNintendoLifeIsOff() {
        assertFalse(org.bunnys.bunnynexus.nintendo.SwitchNewsSystem.enabled(org.bunnys.handler.utils.TokenLoader::getEnvQuietly));
        assertFalse(FreebieStore.SWITCH_NEWS.offered());
        assertFalse(FreebieStore.SWITCH_NEWS.retired(), "not retired: rows saved while it was on are still read as Switch news");
        assertEquals(List.of(FreebieStore.SWITCH, FreebieStore.SWITCH_ITEMS), FreebieSection.SWITCH.stores());
        assertEquals("", org.bunnys.bunnynexus.commands.freebies.FreebieDashboardForms.newsNote(FreebieSection.SWITCH),
                "the picker doesn't advertise Switch Online news");
        assertTrue(FreebieStore.offered(FreebieStore.SWITCH_NEWS, true), "with the source on it is offered");
        assertFalse(FreebieStore.offered(FreebieStore.SWITCH_NEWS, false));
        assertEquals(FreebieSection.values().length, Arrays.stream(FreebieSection.values()).map(FreebieSection::code).distinct().count());
        assertTrue(FreebieSection.byCode("mm").isEmpty());
        var some = EnumSet.of(FreebieSection.MOBILE, FreebieSection.MAJOR_PC);
        assertEquals("mp", FreebieSection.encode(some));
        assertEquals(some, FreebieSection.decode("pm"));
        assertEquals(FreebieSection.CONSOLES, FreebieSection.decode("c?x"), "the old Console code reads as all three consoles; unknown codes are skipped");
        assertEquals(EnumSet.of(FreebieSection.XBOX), FreebieSection.decode("?x"));
        assertEquals("sxn", FreebieSection.encode(FreebieSection.decode("c")), "c is read, never written");
    }

    @Test void minorSectionsCanBeReviewedInTheirOwnChannel() {
        List<String> problems = new ArrayList<>();
        var single = FreebieConfig.load(Map.of("FREEBIE_REVIEW_CHANNEL_ID", MAIN, "FREEBIE_OWNER_IDS", OWNER)::get, problems).orElseThrow();
        assertEquals(MAIN, single.reviewChannelFor(FreebieStore.ITCHIO));
        assertEquals(MAIN, single.reviewChannelFor(FreebieStore.STEAM));

        var split = FreebieConfig.load(Map.of("FREEBIE_REVIEW_CHANNEL_ID", MAIN, "FREEBIE_OTHER_REVIEW_CHANNEL_ID", OTHER,
                "FREEBIE_OWNER_IDS", OWNER)::get, problems).orElseThrow();
        assertEquals(MAIN, split.reviewChannelFor(FreebieStore.EPIC));
        assertEquals(OTHER, split.reviewChannelFor(FreebieStore.ITCHIO));
        assertEquals(OTHER, split.reviewChannelFor(FreebieStore.ANDROID));
        assertTrue(split.isReviewChannel(MAIN) && split.isReviewChannel(OTHER));
        assertFalse(split.isReviewChannel("1187559385359200318"));
        assertTrue(problems.isEmpty());

        // A mistyped second channel fails closed instead of silently reviewing in the wrong place.
        assertTrue(FreebieConfig.load(Map.of("FREEBIE_REVIEW_CHANNEL_ID", MAIN, "FREEBIE_OTHER_REVIEW_CHANNEL_ID", "general",
                "FREEBIE_OWNER_IDS", OWNER)::get, problems).isEmpty());
    }

    @Test void aBrokenSecondReviewChannelFallsBackToTheMainOne() throws Exception {
        var config = new FreebieConfig(MAIN, OTHER, Set.of(OWNER), 10);
        var repository = mock(FreebieRepository.class);
        var subscriptions = mock(FreebieSubscriptions.class);
        when(subscriptions.audience(any())).thenReturn(new FreebieSubscriptions.Audience(0, 0));
        var jda = mock(JDA.class);
        var main = mock(GuildMessageChannel.class, RETURNS_DEEP_STUBS);
        when(main.canTalk()).thenReturn(true);
        var posted = mock(Message.class);
        when(posted.getId()).thenReturn("1234567890123456789");
        when(main.sendMessage(any(MessageCreateData.class)).setNonce(anyString()).timeout(anyLong(), any()).submit())
                .thenReturn(CompletableFuture.completedFuture(posted));
        when(jda.getChannelById(GuildMessageChannel.class, MAIN)).thenReturn(main);
        when(jda.getChannelById(GuildMessageChannel.class, OTHER)).thenReturn(null); // deleted, or the bot lost access

        var itch = FreebieUnitTest.offer("Indie", FreebieStore.ITCHIO);
        var store = mock(FreebieReviewStore.class);
        when(repository.reviews()).thenReturn(store);
        when(store.destination(any(), anyString(), any())).thenReturn(true);
        when(store.owns(any(), any())).thenReturn(true);
        var claim = new FreebieReviewStore.Claim(itch, "token", false, null);
        new FreebieReviewChannel(config, repository, subscriptions, () -> jda, Runnable::run, java.time.Clock.systemUTC()).post(jda, claim);
        verify(store).sent(eq(claim), eq(MAIN), eq("1234567890123456789"), any());
    }

    @Test void everyReviewPingsTheOwners() {
        try (var major = FreebieMessages.review(FreebieUnitTest.offer("X", FreebieStore.STEAM), 1, 1, Set.of(OWNER));
             var minor = FreebieMessages.review(FreebieUnitTest.offer("Y", FreebieStore.ITCHIO), 1, 1, Set.of(OWNER))) {
            assertEquals(Set.of(OWNER), major.getMentionedUsers());
            assertTrue(V2.text(major.getComponents()).startsWith("<@" + OWNER + ">"));
            assertEquals(Set.of(OWNER), minor.getMentionedUsers());
            assertTrue(V2.text(minor.getComponents()).startsWith("<@" + OWNER + ">"));
            assertTrue(major.getAllowedMentions().isEmpty() && minor.getMentionedRoles().isEmpty(), "only the owners, never roles or everyone");
            assertTrue(V2.text(minor.getComponents()).contains("indie & other pc"));
        }
    }
}
