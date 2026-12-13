package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** DM eligibility, the DM card, error classification, the consent-first subscribe flow and the cap setting. */
class FreebieDmTest {
    final Instant now = FreebieLifecycleTest.END.minus(Duration.ofHours(30));
    final FreebieOffer epic = FreebieLifecycleTest.live();

    @Test void onlyLiveApprovedOffersInAFollowedSectionAreSent() {
        assertTrue(FreebieDm.wants(EnumSet.of(FreebieSection.MAJOR_PC), epic, now));
        assertFalse(FreebieDm.wants(EnumSet.of(FreebieSection.PLAYSTATION, FreebieSection.MOBILE), epic, now), "other sections");
        assertFalse(FreebieDm.wants(EnumSet.allOf(FreebieSection.class),
                FreebieLifecycleTest.offer(FreebieOffer.State.STOPPED, false, Optional.of(FreebieLifecycleTest.END), false, true), now));
        assertFalse(FreebieDm.wants(EnumSet.allOf(FreebieSection.class),
                FreebieLifecycleTest.offer(FreebieOffer.State.COMPLETED, true, Optional.of(FreebieLifecycleTest.END), false, true), now), "gone");
        assertFalse(FreebieDm.wants(EnumSet.allOf(FreebieSection.class),
                FreebieLifecycleTest.offer(FreebieOffer.State.APPROVED, false, Optional.of(FreebieLifecycleTest.END), false, false), now), "never approved");
        assertFalse(FreebieDm.wants(EnumSet.allOf(FreebieSection.class), epic, FreebieLifecycleTest.END), "ended");
        assertTrue(FreebieDm.wants(EnumSet.allOf(FreebieSection.class),
                FreebieLifecycleTest.offer(FreebieOffer.State.COMPLETED, false, Optional.of(FreebieLifecycleTest.END), false, true), now));
    }

    @Test void theDailyCapUsesUtcDays() {
        assertEquals("2026-10-09", FreebieDm.day(Instant.parse("2026-10-09T23:59:59Z")));
        assertEquals("2026-10-10", FreebieDm.day(Instant.parse("2026-10-10T00:00:00Z")));
        assertEquals(5, FreebieDm.DAILY_CAP);
    }

    static List<Button> buttons(MessageCreateData data) {
        return V2.buttons(data.getComponents());
    }

    @Test void theDmCardIsTheAlertCardWithoutAnyMentionPlusUnsubscribe() {
        String job = FreebieDm.jobId(epic.id(), "400000000000000000");
        var card = FreebieDm.card(epic, job);
        assertFalse(V2.text(card.getComponents()).contains("<@"), "no role ping in a DM");
        assertTrue(card.getAllowedMentions().isEmpty());
        assertTrue(card.getMentionedRoles().isEmpty());
        assertTrue(card.getMentionedUsers().isEmpty());
        assertFalse(card.isMentionRepliedUser());
        assertTrue(card.isUsingComponentsV2(), "the same card as channel alerts");
        assertTrue(V2.text(card.getComponents()).contains("-# Powered by GamerPower • ref " + FreebieDm.reference(job)));
        assertTrue(FreebieDm.carriesReference(V2.posted(card.getComponents()), job));
        var unsubscribe = buttons(card).getLast();
        assertEquals("Unsubscribe", unsubscribe.getLabel());
        assertEquals(FreebieDm.UNSUBSCRIBE_PREFIX, unsubscribe.getCustomId(), "stateless: no user ID in the button");
        assertTrue(buttons(card).getFirst().getLabel().startsWith("Claim"));
        assertNotEquals(FreebieDm.reference(job), FreebieMessages.reference(epic.id() + "|400000000000000000"),
                "a DM reference never matches a channel alert's");
    }

    @Test void undeliverableUsersAreUnreachableOtherErrorsRetryOrFail() {
        assertEquals(FreebieDm.Outcome.UNREACHABLE, FreebieDm.classify(FreebieLifecycleTest.discord(ErrorResponse.CANNOT_SEND_TO_USER, false, 50007)));
        assertEquals(FreebieDm.Outcome.UNREACHABLE, FreebieDm.classify(new CompletionException(FreebieLifecycleTest.discord(ErrorResponse.UNKNOWN_USER, false, 10013))));
        assertEquals(FreebieDm.Outcome.RETRY, FreebieDm.classify(FreebieLifecycleTest.discord(ErrorResponse.SERVER_ERROR, true, 0)));
        assertEquals(FreebieDm.Outcome.RETRY, FreebieDm.classify(new TimeoutException()));
        assertEquals(FreebieDm.Outcome.FAIL, FreebieDm.classify(FreebieLifecycleTest.discord(ErrorResponse.INVALID_FORM_BODY, false, 50035)));
    }

    // ------------------------------------------------------------------ subscribe

    final FreebieRepository repository = mock(FreebieRepository.class);
    final FreebieDmSubscribers subscribers = mock(FreebieDmSubscribers.class);
    final FreebieDmJobs jobs = mock(FreebieDmJobs.class);

    FreebieDmService service(int cap) {
        when(repository.dmSubscribers()).thenReturn(subscribers);
        when(repository.dmJobs()).thenReturn(jobs);
        var config = new FreebieConfig("100000000000000099", "100000000000000099", Set.of("333644367539470337"), 10, 90, cap);
        return new FreebieDmService(config, repository, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test void aNewSubscriptionIsSavedOnlyAfterTheConsentDmIsAccepted() {
        var dms = service(100);
        when(subscribers.reserve(eq("u"), any(), any(), eq(100), eq(now))).thenReturn(new FreebieDmSubscribers.Held(FreebieDmSubscribers.Reserve.RESERVED, "s"));
        when(subscribers.activate("u", "s", now)).thenReturn(true);
        List<MessageCreateData> sent = new ArrayList<>();
        assertEquals(FreebieDmService.Subscribed.SUBSCRIBED, DmTests.subscribe(dms, "u", EnumSet.of(FreebieSection.MAJOR_PC), m -> sent.add(m)));
        assertEquals(1, sent.size());
        assertTrue(sent.getFirst().getAllowedMentions().isEmpty());
        var order = inOrder(subscribers);
        order.verify(subscribers).reserve(eq("u"), any(), any(), eq(100), eq(now));
        order.verify(subscribers).activate("u", "s", now);
    }

    @Test void aRefusedConsentDmSavesNothingAndFreesTheSlot() {
        var dms = service(100);
        when(subscribers.reserve(eq("u"), any(), any(), anyInt(), any())).thenReturn(new FreebieDmSubscribers.Held(FreebieDmSubscribers.Reserve.RESERVED, "s"));
        assertEquals(FreebieDmService.Subscribed.DM_CLOSED, DmTests.subscribe(dms, "u", EnumSet.of(FreebieSection.MOBILE), m -> false));
        verify(subscribers).release("u", "s");
        verify(subscribers, never()).activate(any(), any(), any());
        assertThrows(IllegalStateException.class, () -> DmTests.subscribe(dms, "u", EnumSet.of(FreebieSection.MOBILE), m -> { throw new IllegalStateException(); }));
        verify(subscribers, times(2)).release("u", "s");
    }

    @Test void editingFullAndDisabledNeverSendAConsentDm() {
        var dms = service(100);
        when(subscribers.find("edit", now)).thenReturn(Optional.of(DmTests.row("edit", FreebieSection.MOBILE)));
        when(subscribers.edit(any(), any(), any(), any())).thenReturn(true);
        when(subscribers.reserve(eq("full"), any(), any(), anyInt(), any())).thenReturn(new FreebieDmSubscribers.Held(FreebieDmSubscribers.Reserve.FULL, null));
        assertEquals(FreebieDmService.Subscribed.EDITED, DmTests.subscribe(dms, "edit", EnumSet.of(FreebieSection.PLAYSTATION), m -> fail("no DM")));
        assertEquals(FreebieDmService.Subscribed.FULL, DmTests.subscribe(dms, "full", EnumSet.of(FreebieSection.PLAYSTATION), m -> fail("no DM")));
        assertFalse(service(0).enabled());
    }

    @Test void unsubscribingRemovesOnlyThatUserAndEndsTheirQueuedDms() {
        var dms = service(100);
        when(subscribers.unsubscribe("me")).thenReturn(true);
        assertEquals(new FreebieDmService.Off(true, 0), dms.turnOff("me"));
        verify(subscribers).unsubscribe("me");
        verify(jobs).stopForUser("me", now);
        verifyNoMoreInteractions(subscribers);
    }

    @Test void theSubscriberCapComesFromTheEnvironmentWithASafeDefault() {
        List<String> warnings = new ArrayList<>();
        assertEquals(100, FreebieConfig.dmMaxSubscribers(null, warnings::add));
        assertEquals(0, FreebieConfig.dmMaxSubscribers("0", warnings::add));
        assertEquals(250, FreebieConfig.dmMaxSubscribers(" 250 ", warnings::add));
        assertTrue(warnings.isEmpty());
        assertEquals(100, FreebieConfig.dmMaxSubscribers("-1", warnings::add));
        assertEquals(100, FreebieConfig.dmMaxSubscribers("lots", warnings::add));
        assertEquals(2, warnings.size());
        Map<String, String> env = Map.of("FREEBIE_REVIEW_CHANNEL_ID", "100000000000000099", "FREEBIE_OWNER_IDS", "333644367539470337",
                "FREEBIE_DM_MAX_SUBSCRIBERS", "0");
        var config = FreebieConfig.load(env::get, new ArrayList<>()).orElseThrow();
        assertFalse(config.dmEnabled(), "0 turns DM alerts off without disabling the rest");
    }

    @Test void theSummaryReportsDmTotalsInOneLine() {
        var counts = new FreebieRepository.Counts(3, 0, 0, 0);
        var summary = FreebieMessages.summary(epic, counts, List.of(), Map.of(), new FreebieDmJobs.Totals(4, 1, 0, 0, 2));
        var text = V2.text(summary.getComponents());
        assertTrue(text.contains("**Personal DMs** · 4 sent · 2 still queued · 1 over the daily limit · 0 failed · 0 cancelled"), text);
        var none = FreebieMessages.summary(epic, counts, List.of(), Map.of(), new FreebieDmJobs.Totals(0, 0, 0, 0, 0));
        assertFalse(V2.text(none.getComponents()).contains("Personal DMs"));
    }
    private static List<String> ids(List<? extends net.dv8tion.jda.api.components.MessageTopLevelComponent> top) {
        return V2.buttons(top).stream().map(b -> b.getCustomId() == null ? b.getUrl() : b.getCustomId()).toList();
    }

    @Test void unsubscribeTurnsIntoSubscribeAndBackLeavingTheRestAlone() {
        var sections = EnumSet.of(FreebieSection.MAJOR_PC, FreebieSection.MOBILE);
        String subscribe = FreebieDm.RESUBSCRIBE_PREFIX + ":" + FreebieSection.encode(sections);
        for (var top : List.of(FreebieDm.consent(sections).getComponents(), FreebieDm.card(epic, "job").getComponents())) {
            var off = FreebieDm.swapped(net.dv8tion.jda.api.components.tree.MessageComponentTree.of(top), FreebieDm.subscribeButton(sections));
            var ids = ids(off.getComponents());
            assertTrue(ids.contains(subscribe), ids.toString());
            assertFalse(ids.contains(FreebieDm.UNSUBSCRIBE_PREFIX));
            assertEquals(V2.buttons(top).size(), ids.size(), "only that button changes");
            assertEquals(V2.text(top), V2.text(off.getComponents()));
            var back = ids(FreebieDm.swapped(off, FreebieDm.unsubscribeButton(sections)).getComponents());
            assertEquals(ids(top).size(), back.size(), "and back");
            assertTrue(back.contains(FreebieDm.UNSUBSCRIBE_PREFIX + ":" + FreebieSection.encode(sections)), back.toString());
        }
        assertTrue(FreebieDm.subscribeButton(EnumSet.allOf(FreebieSection.class)).getCustomId().length() <= 100);
        assertEquals(FreebieDm.RESUBSCRIBE_PREFIX + ":", FreebieDm.subscribeButton(Set.of()).getCustomId(), "already off: sections unknown");
        // A game DM that ends later keeps whichever of the two it shows.
        var off = FreebieDm.swapped(net.dv8tion.jda.api.components.tree.MessageComponentTree.of(FreebieDm.card(epic, "job").getComponents()),
                FreebieDm.subscribeButton(sections));
        assertTrue(ids(FreebieLifecycleMessages.endedCard(epic, "dm|job", off.getComponents(), false, now).getComponents()).contains(subscribe));
    }

    @Test void pickingSectionsOnlyAsksForConfirmationAndNamesWhatHappensNext() {
        String user = "400000000000000000";
        var picker = FreebieDm.pickerCard(user, Optional.empty()).message();
        assertTrue(V2.buttons(picker.getComponents()).isEmpty(), "a new subscriber has nothing to confirm yet");
        assertTrue(V2.text(picker.getComponents()).contains("confirm before anything is turned on"));
        var subscribed = FreebieDm.pickerCard(user, Optional.of(EnumSet.of(FreebieSection.MAJOR_PC))).message();
        assertEquals(List.of(FreebieDm.UNSUBSCRIBE_PREFIX), V2.buttons(subscribed.getComponents()).stream().map(Button::getCustomId).toList());

        var sections = EnumSet.of(FreebieSection.MAJOR_PC);
        var ask = FreebieDm.confirmCard(user, sections, false, "a".repeat(32)).message();
        assertTrue(V2.text(ask.getComponents()).contains("I send you one DM to check I can reach you"));
        var ids = V2.buttons(ask.getComponents()).stream().map(Button::getCustomId).toList();
        assertEquals(List.of(FreebieDm.CONFIRM_PREFIX + ":yes:" + user + ":" + FreebieSection.encode(sections) + ":" + "a".repeat(32),
                FreebieDm.CONFIRM_PREFIX + ":no:" + user), ids);
        assertTrue(ids.stream().allMatch(id -> id.length() <= 100), "Discord custom ID limit");
        var change = FreebieDm.confirmCard(user, sections, true, "a".repeat(32)).message();
        assertEquals("Save", V2.buttons(change.getComponents()).getFirst().getLabel());
        assertTrue(V2.text(change.getComponents()).contains("No DM is sent"));
    }

    @Test void anEndedDmCardIsRecognisedAsEnded() {
        String job = FreebieDm.jobId(epic.id(), "400000000000000000");
        var card = FreebieDm.card(epic, job).getComponents();
        String reference = FreebieDm.reference(job);
        assertFalse(FreebieLifecycleMessages.isEnded(V2.posted(card), reference));
        var ended = FreebieLifecycleMessages.endedCard(epic, "dm|" + job, card, false, Instant.now()).getComponents();
        assertTrue(FreebieLifecycleMessages.isEnded(V2.posted(ended), reference));
        assertTrue(FreebieMessages.carriesReference(V2.posted(ended), reference), "same reference after the edit");
    }
}
