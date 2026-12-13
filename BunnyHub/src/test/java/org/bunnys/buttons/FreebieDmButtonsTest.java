package org.bunnys.buttons;

import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.interactions.InteractionHook;
import org.bunnys.bunnynexus.botapi.RateLimiter;
import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieDmDelivery;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieDmService.State;
import org.bunnys.bunnynexus.freebies.FreebieDmService.Subscribed;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Unsubscribe and Subscribe in Discord: only the clicker's own DMs, the website's limits, and a button that follows what was recorded. */
class FreebieDmButtonsTest {
    static final String USER = "400000000000000001";
    static final Set<FreebieSection> PC = EnumSet.of(FreebieSection.MAJOR_PC), PC_MOBILE = EnumSet.of(FreebieSection.MAJOR_PC, FreebieSection.MOBILE);
    final RateLimiter limiter = new RateLimiter(Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC));
    final FreebieDmDelivery.Consent consent = (data, ticket) -> FreebieDmDelivery.Delivery.SENT;
    final FreebieDmService dms = mock(FreebieDmService.class);

    static FreebieDmService.Status status(State state, Set<FreebieSection> sections) {
        return new FreebieDmService.Status(true, state, sections, "v1", false, OptionalInt.empty(), Optional.empty());
    }
    static String id(FreebieDmToggle.Result r) { return r.swap().map(Button::getCustomId).orElse(null); }
    static String subscribe(Set<FreebieSection> s) { return FreebieDm.RESUBSCRIBE_PREFIX + ":" + FreebieSection.encode(s); }
    static String unsubscribe(Set<FreebieSection> s) { return FreebieDm.UNSUBSCRIBE_PREFIX + ":" + FreebieSection.encode(s); }

    // ------------------------------------------------------------------ Unsubscribe

    @Test void unsubscribeTurnsOffTheClickerOnlyAndOffersWhatTheyHad() {
        when(dms.status(USER)).thenReturn(status(State.ON, PC_MOBILE));
        when(dms.current(USER)).thenReturn(Optional.of(PC_MOBILE));
        when(dms.turnOff(USER)).thenReturn(new FreebieDmService.Off(true, 0));
        var r = FreebieDmToggle.off(dms, limiter, USER, PC);
        assertTrue(r.text().startsWith("Done."), r.text());
        assertEquals(subscribe(PC_MOBILE), id(r), "what they had, not what the message names");
        verify(dms).turnOff(USER);
        verify(dms, never()).turnOff(argThat(u -> !u.equals(USER)));
    }

    @Test void alreadyOffStillSwapsUsingTheMessagesSectionsOrThePicker() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()));
        when(dms.current(USER)).thenReturn(Optional.empty());
        when(dms.turnOff(USER)).thenReturn(new FreebieDmService.Off(false, 0));
        var named = FreebieDmToggle.off(dms, limiter, USER, PC);
        assertEquals("DMs are already off.", named.text());
        assertEquals(subscribe(PC), id(named));
        var unknown = FreebieDmToggle.off(dms, limiter, USER, Set.of());
        assertEquals(FreebieDm.RESUBSCRIBE_PREFIX + ":", id(unknown), "no sections: Subscribe shows the picker");
    }

    @Test void aMessageStillLeavingIsSaid() {
        when(dms.status(USER)).thenReturn(status(State.ON, PC));
        when(dms.current(USER)).thenReturn(Optional.of(PC));
        when(dms.turnOff(USER)).thenReturn(new FreebieDmService.Off(true, 1));
        var r = FreebieDmToggle.off(dms, limiter, USER, Set.of());
        assertTrue(r.text().contains("One message already being sent may still arrive."), r.text());
        assertEquals(subscribe(PC), id(r));
    }

    @Test void twentyQuickUnsubscribesWhileOnNeverRefuseTheOneThatTurnsDmsOff() {
        // The allowance is already used up by earlier presses while off.
        for (int i = 0; i < 30; i++) limiter.take(RateLimiter.Limit.TURN_OFF, USER);
        var on = new java.util.concurrent.atomic.AtomicBoolean(true);
        when(dms.status(USER)).thenAnswer(x -> status(on.get() ? State.ON : State.OFF, on.get() ? PC : Set.of()));
        when(dms.current(USER)).thenAnswer(x -> on.get() ? Optional.of(PC) : Optional.empty());
        when(dms.turnOff(USER)).thenAnswer(x -> new FreebieDmService.Off(on.getAndSet(false), 0));
        var answers = new ArrayList<FreebieDmToggle.Result>();
        for (int i = 0; i < 20; i++) answers.add(FreebieDmToggle.off(dms, limiter, USER, PC));
        assertTrue(answers.get(0).text().startsWith("Done."), answers.get(0).text());
        assertEquals(subscribe(PC), id(answers.get(0)));
        assertTrue(answers.subList(1, 20).stream().allMatch(r -> r.text().equals(FreebieDmToggle.LIMITED) && r.swap().isEmpty()),
                "the rest, already off, are limited");
        verify(dms, times(1)).turnOff(USER);
    }

    @Test void anUnreadableStateNeverStopsUnsubscribe() {
        for (int i = 0; i < 30; i++) limiter.take(RateLimiter.Limit.TURN_OFF, USER);
        when(dms.status(USER)).thenThrow(new com.mongodb.MongoException("down"));
        when(dms.current(USER)).thenReturn(Optional.of(PC));
        when(dms.turnOff(USER)).thenReturn(new FreebieDmService.Off(true, 0));
        assertTrue(FreebieDmToggle.off(dms, limiter, USER, PC).text().startsWith("Done."));
    }

    @Test void spamWhileAlreadyOffIsLimited() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()));
        when(dms.current(USER)).thenReturn(Optional.empty());
        when(dms.turnOff(USER)).thenReturn(new FreebieDmService.Off(false, 0));
        var answers = new ArrayList<String>();
        for (int i = 0; i < 20; i++) answers.add(FreebieDmToggle.off(dms, limiter, USER, PC).text());
        int burst = RateLimiter.Limit.TURN_OFF.burst;
        assertEquals(java.util.Collections.nCopies(burst, "DMs are already off."), answers.subList(0, burst));
        assertEquals(java.util.Collections.nCopies(20 - burst, FreebieDmToggle.LIMITED), answers.subList(burst, 20));
        verify(dms, times(burst)).turnOff(USER);
    }

    // ------------------------------------------------------------------ Subscribe

    @Test void subscribeTurnsTheSectionsBackOnAndOnlyThenShowsUnsubscribe() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()), status(State.ON, PC_MOBILE));
        when(dms.subscribe(USER, "v1", PC_MOBILE, consent)).thenReturn(Subscribed.SUBSCRIBED);
        var r = FreebieDmToggle.on(dms, limiter, USER, PC_MOBILE, consent);
        assertTrue(r.text().startsWith("**Free-game DMs are on**"), r.text());
        assertEquals(unsubscribe(PC_MOBILE), id(r));
    }

    @Test void subscribeSharesTheWebsitesSaveLimitAndSendsNothingWhenRefused() {
        for (int i = 0; i < RateLimiter.Limit.USER_WRITE.burst; i++) assertTrue(limiter.take(RateLimiter.Limit.USER_WRITE, USER).allowed(), "web saves");
        var r = FreebieDmToggle.on(dms, limiter, USER, PC, consent);
        assertEquals("Too many tries in a short time. Try again in a minute.", r.text());
        assertTrue(r.swap().isEmpty(), "Subscribe stays");
        verifyNoInteractions(dms);
        assertTrue(FreebieDmToggle.on(mock(FreebieDmService.class, RETURNS_DEEP_STUBS), limiter, "400000000000000002", Set.of(), consent).picker().isPresent(),
                "per person: someone else is not limited");
    }

    @Test void anUnclearAnswerKeepsSubscribe() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()));
        when(dms.subscribe(eq(USER), any(), any(), any())).thenReturn(Subscribed.DM_UNKNOWN);
        var r = FreebieDmToggle.on(dms, limiter, USER, PC, consent);
        assertEquals("**Discord gave no clear answer, so DMs are off.** Check your DMs.", r.text());
        assertTrue(r.swap().isEmpty());
    }

    @Test void refusalsKeepSubscribe() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()));
        for (var refused : List.of(Subscribed.FULL, Subscribed.DISABLED, Subscribed.BUSY, Subscribed.DM_CLOSED, Subscribed.NO_SHARED_SERVER, Subscribed.CONFLICT)) {
            when(dms.subscribe(eq(USER), any(), any(), any())).thenReturn(refused);
            var r = FreebieDmToggle.on(dms, limiter, USER, PC, consent);
            assertTrue(r.swap().isEmpty(), refused + " keeps Subscribe");
            assertFalse(r.text().isBlank(), refused + " says why");
        }
    }

    @Test void turnedOffAgainBeforeTheButtonChangesKeepsSubscribe() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()), status(State.OFF, Set.of()));
        when(dms.subscribe(eq(USER), any(), any(), any())).thenReturn(Subscribed.SUBSCRIBED);
        var r = FreebieDmToggle.on(dms, limiter, USER, PC, consent);
        assertTrue(r.swap().isEmpty(), "Unsubscribe only when the bot recorded DMs as on");
        assertEquals("DMs were turned off again meanwhile.", r.text());
    }

    @Test void dmsAlreadyOnAreLeftAsTheyAre() {
        when(dms.status(USER)).thenReturn(status(State.ON, EnumSet.of(FreebieSection.PLAYSTATION)));
        var r = FreebieDmToggle.on(dms, limiter, USER, PC, consent);
        assertTrue(r.text().contains("already on"), r.text());
        assertEquals(unsubscribe(EnumSet.of(FreebieSection.PLAYSTATION)), id(r));
        verify(dms, never()).subscribe(any(), any(), any(), any());
    }

    @Test void withoutSectionsItShowsThePickerAndTurnsNothingOn() {
        when(dms.status(USER)).thenReturn(status(State.OFF, Set.of()));
        var r = FreebieDmToggle.on(dms, limiter, USER, Set.of(), consent);
        assertTrue(r.picker().isPresent());
        assertTrue(r.swap().isEmpty());
        verify(dms, never()).subscribe(any(), any(), any(), any());
    }

    @Test void tamperedOrUnknownCodesNameNoSections() {
        String p = FreebieDm.RESUBSCRIBE_PREFIX;
        assertEquals(PC_MOBILE, FreebieDm.codes(new String[]{p, FreebieSection.encode(PC_MOBILE)}));
        String pc = FreebieSection.encode(PC);
        for (String[] args : List.of(new String[]{p}, new String[]{p, ""}, new String[]{p, "?"}, new String[]{p, pc + "?"},
                new String[]{p, pc + pc}, new String[]{p, pc, "extra"}, new String[]{p, "400000000000000002"}))
            assertEquals(Set.of(), FreebieDm.codes(args), String.join(":", args));
    }

    @Test void theIdsCarryNoUser() {
        assertEquals(FreebieDm.UNSUBSCRIBE_PREFIX, new FreebieDmButtons().getPrefix());
        assertEquals(FreebieDm.RESUBSCRIBE_PREFIX, new FreebieDmResubscribeButtons().getPrefix());
        assertEquals(FreebieDm.UNSUBSCRIBE_PREFIX, FreebieDm.unsubscribeButton().getCustomId());
        assertEquals(unsubscribe(PC), FreebieDm.unsubscribeButton(PC).getCustomId());
        assertEquals(subscribe(PC), FreebieDm.subscribeButton(PC).getCustomId());
    }

    // ------------------------------------------------------------------ the answer and the edit

    @Test void aFailedEditStillAnswersAndUndoesNothing() {
        var hook = mock(InteractionHook.class, RETURNS_DEEP_STUBS);
        var message = mock(Message.class);
        when(message.getComponentTree()).thenThrow(new IllegalStateException("gone"));
        when(dms.status(USER)).thenReturn(status(State.ON, PC));
        when(dms.current(USER)).thenReturn(Optional.of(PC));
        when(dms.turnOff(USER)).thenReturn(new FreebieDmService.Off(true, 0));
        var r = FreebieDmToggle.off(dms, limiter, USER, Set.of());
        assertDoesNotThrow(() -> FreebieDmToggle.respond(hook, message, r));
        verify(hook).sendMessage(any(net.dv8tion.jda.api.utils.messages.MessageCreateData.class));
        verify(dms).status(USER);
        verify(dms).current(USER);
        verify(dms, times(1)).turnOff(USER);
        verifyNoMoreInteractions(dms);
    }
}
