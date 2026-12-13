package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.*;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.restaction.MessageEditAction;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.bunnys.bunnynexus.freebies.FreebieLifecycleStore.Job;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FreebieDmLifecycleWorkerTest {
    private final Instant now = Instant.parse("2026-10-13T00:00:00Z");
    private final FreebieRepository repository = mock(FreebieRepository.class);
    private final FreebieLifecycleStore jobs = mock(FreebieLifecycleStore.class);
    private final JDA client = mock(JDA.class);
    private final PrivateChannel channel = mock(PrivateChannel.class);
    private final Message message = mock(Message.class);
    private final User author = mock(User.class);
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final AtomicInteger shared = new AtomicInteger(), background = new AtomicInteger();
    private final String dmId = "gamerpower:1|400000000000000001";
    private final String reference = FreebieDm.reference(dmId);
    private final Job job = new Job("edit|dm|" + dmId, FreebieLifecycle.Kind.EDIT, "gamerpower:1", "dm|" + dmId,
            null, "500000000000000001", "600000000000000001", true, 0, 1, false, "token", "400000000000000001");
    private final FreebieOffer offer = FreebieUnitTest.offer("Game", FreebieStore.EPIC);
    private FreebieLifecycleWorker worker;

    /** The DM as Discord returns it: a Components V2 card. */
    private void posted(List<? extends net.dv8tion.jda.api.components.MessageTopLevelComponent> top) {
        when(message.isUsingComponentsV2()).thenReturn(true);
        when(message.getEmbeds()).thenReturn(List.of());
        doReturn(top).when(message).getComponents();
        when(message.getComponentTree()).thenReturn(net.dv8tion.jda.api.components.tree.MessageComponentTree.of(top));
    }

    @BeforeEach void setup() {
        when(repository.lifecycle()).thenReturn(jobs);
        when(jobs.claim(any(), any())).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
        when(jobs.owns(job, now)).thenReturn(true);
        var self = mock(SelfUser.class);
        when(self.getId()).thenReturn("bot");
        when(client.getSelfUser()).thenReturn(self);
        doReturn(action(CompletableFuture.completedFuture(channel))).when(client).openPrivateChannelById(job.recipientId());
        when(channel.getId()).thenReturn(job.channelId());
        doReturn(action(CompletableFuture.completedFuture(message))).when(channel).retrieveMessageById(job.messageId());
        when(author.getId()).thenReturn("bot");
        when(message.getAuthor()).thenReturn(author);
        when(message.getId()).thenReturn(job.messageId());
        posted(FreebieDm.card(offer, dmId).getComponents());
        when(repository.offer(job.offerId())).thenReturn(Optional.of(offer));
        var edit = mock(MessageEditAction.class, RETURNS_SELF);
        when(edit.submit()).thenReturn(CompletableFuture.completedFuture(message));
        when(message.editMessage(any(MessageEditData.class))).thenReturn(edit);
        when(repository.dmSubscribers()).thenReturn(subscribers);
        when(subscribers.sections(job.recipientId())).thenReturn(Optional.of(EnumSet.of(FreebieSection.MAJOR_PC)));
        worker = new FreebieLifecycleWorker(repository, mock(FreebieSubscriptions.class), tasks::add, Clock.fixed(now, ZoneOffset.UTC))
                .withGate(gate, () -> dmsOn);
    }
    final FreebieDmSubscribers subscribers = mock(FreebieDmSubscribers.class);
    final FreebieDmGate gate = new FreebieDmGate();
    boolean dmsOn = true;

    @Test void theDmOfSomeoneWhoTurnedOffIsLeftAlone() {
        when(subscribers.sections(job.recipientId())).thenReturn(Optional.empty());
        run();
        verify(jobs).skipped(job, FreebieLifecycle.Skip.UNSUBSCRIBED, now);
        verify(client, never()).openPrivateChannelById(anyString());
        assertEquals(0, gate.people());
    }

    @Test void noDmIsEditedWhileDmsAreOffForEveryone() {
        dmsOn = false;
        run();
        verify(message, never()).editMessage(any(MessageEditData.class));
    }

    @Test void theEditIsAskedAboutRightBeforeItLeaves() {
        var check = org.mockito.ArgumentCaptor.forClass(java.util.function.BooleanSupplier.class);
        var edit = mock(MessageEditAction.class, RETURNS_SELF);
        var answer = new CompletableFuture<Message>();
        when(edit.submit()).thenReturn(answer);
        when(message.editMessage(any(MessageEditData.class))).thenReturn(edit);
        run();
        verify(edit).setCheck(check.capture());
        assertTrue(check.getValue().getAsBoolean());
        assertTrue(gate.turnedOff(job.recipientId()).isEmpty(), "an edit is not a message that may still arrive");
        assertFalse(check.getValue().getAsBoolean(), "not retried after Turn Off");
        answer.completeExceptionally(new CancellationException());
        drain();
        verify(jobs).skipped(job, FreebieLifecycle.Skip.UNSUBSCRIBED, now);
        assertEquals(0, gate.people());
    }

    @SuppressWarnings("unchecked")
    private static <T> CacheRestAction<T> action(CompletableFuture<T> result) {
        CacheRestAction<T> action = mock(CacheRestAction.class, RETURNS_SELF);
        when(action.submit()).thenReturn(result);
        return action;
    }
    private void drain() { while (!tasks.isEmpty()) tasks.remove().run(); }
    private void run() { worker.tick(client, shared, background); drain(); }

    @Test void editsSavedDmAndKeepsUnsubscribeAndExactReference() {
        worker.tick(client, shared, background);
        assertEquals(1, background.get());
        assertEquals(1, shared.get());
        drain();
        var edit = ArgumentCaptor.forClass(MessageEditData.class);
        verify(message).editMessage(edit.capture());
        var top = edit.getValue().getComponents();
        assertTrue(V2.text(top).contains("withdrawn"), V2.text(top));
        assertTrue(FreebieMessages.carriesReference(V2.posted(top), reference), "the exact reference is kept");
        assertTrue(V2.buttons(top).stream().anyMatch(b -> FreebieDm.UNSUBSCRIBE_PREFIX.equals(b.getCustomId())));
        assertTrue(V2.buttons(top).stream().noneMatch(b -> b.getLabel().startsWith("Claim")));
        assertTrue(edit.getValue().getAllowedMentions().isEmpty());
        verify(jobs).done(job, job.messageId(), now);
        assertEquals(0, shared.get());
        assertEquals(0, background.get());
        verify(client, never()).getGuildById(anyLong());
    }

    @Test void refusesAnotherAuthorsMessage() {
        when(author.getId()).thenReturn("someone-else");
        run();
        verify(jobs).skipped(job, FreebieLifecycle.Skip.NOT_OURS, now);
        verify(message, never()).editMessage(any(MessageEditData.class));
    }

    @Test void refusesWrongReferenceEvenForBotAuthoredMessage() {
        posted(FreebieDm.card(offer, "different").getComponents());
        run();
        verify(jobs).skipped(job, FreebieLifecycle.Skip.NOT_OURS, now);
        verify(message, never()).editMessage(any(MessageEditData.class));
    }

    @Test void neverSwitchesTheSavedDmChannel() {
        when(channel.getId()).thenReturn("different");
        run();
        verify(channel, never()).retrieveMessageById(anyString());
        verify(jobs).skipped(job, FreebieLifecycle.Skip.UNKNOWN_CHANNEL, now);
    }

    @Test void lostLeaseAndShutdownPreventEdits() {
        when(jobs.owns(job, now)).thenReturn(false);
        run();
        verify(message, never()).editMessage(any(MessageEditData.class));
        verify(jobs, never()).done(any(), any(), any());
        assertEquals(0, shared.get());
        when(jobs.claim(any(), any())).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
        when(jobs.owns(job, now)).thenReturn(true);
        worker.tick(client, shared, background);
        worker.close();
        drain();
        verify(message, never()).editMessage(any(MessageEditData.class));
        assertEquals(0, background.get());
    }

    @Test void alreadyEndedDmCompletesWithoutAnotherEdit() {
        posted(FreebieLifecycleMessages.endedCard(offer, job.deliveryId(), message.getComponents(), true, now).getComponents());
        run();
        verify(jobs).done(job, job.messageId(), now);
        verify(message, never()).editMessage(any(MessageEditData.class));
    }

    @Test void missingMessageAndUnreachableUserAreSkipped() {
        doReturn(action(CompletableFuture.failedFuture(FreebieLifecycleTest.discord(ErrorResponse.UNKNOWN_MESSAGE, false, 10008))))
                .when(channel).retrieveMessageById(job.messageId());
        run();
        verify(jobs).skipped(job, FreebieLifecycle.Skip.UNKNOWN_MESSAGE, now);
        when(jobs.claim(any(), any())).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
        doReturn(action(CompletableFuture.failedFuture(FreebieLifecycleTest.discord(ErrorResponse.CANNOT_SEND_TO_USER, false, 50007))))
                .when(client).openPrivateChannelById(job.recipientId());
        run();
        verify(jobs).skipped(job, FreebieLifecycle.Skip.MISSING_ACCESS, now);
        verify(jobs, never()).retry(any(), any(), anyBoolean(), any(), any());
    }

    @Test void transientReadFailureRetriesWithoutBlindEdit() {
        doReturn(action(CompletableFuture.failedFuture(new TimeoutException()))).when(channel).retrieveMessageById(job.messageId());
        run();
        verify(jobs).retry(eq(job), eq(now.plusSeconds(30)), eq(false), anyString(), eq(now));
        verify(message, never()).editMessage(any(MessageEditData.class));
        assertEquals(0, background.get());
    }

    @Test void fullBackgroundBudgetDoesNotAdmitDmEdits() {
        background.set(FreebieSender.BACKGROUND_SLOTS);
        run();
        verify(jobs, never()).claim(any(), any());
        verify(client, never()).openPrivateChannelById(anyString());
    }
}
