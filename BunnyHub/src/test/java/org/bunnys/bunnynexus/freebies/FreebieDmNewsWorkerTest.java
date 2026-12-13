package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.*;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.handler.cards.Card;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** News DMs: extra alerts sit outside the daily cap; approved Switch news counts like a game. */
class FreebieDmNewsWorkerTest {
    static final String USER = "400000000000000000";
    final Instant now = Instant.parse("2026-12-05T12:00:00Z");
    final FreebieRepository repository = mock(FreebieRepository.class);
    final FreebieDmJobs jobs = mock(FreebieDmJobs.class);
    final FreebieDmSubscribers subscribers = mock(FreebieDmSubscribers.class);
    final FreebieDmNews.Store news = mock(FreebieDmNews.Store.class);
    final JDA client = mock(JDA.class);
    final PrivateChannel dm = mock(PrivateChannel.class);
    final Queue<Runnable> work = new ArrayDeque<>();
    final AtomicInteger shared = new AtomicInteger(), background = new AtomicInteger();
    FreebieDmWorker worker;

    @SuppressWarnings("unchecked")
    @BeforeEach void setup() {
        when(repository.dmJobs()).thenReturn(jobs);
        when(repository.dmSubscribers()).thenReturn(subscribers);
        when(repository.dmNews()).thenReturn(news);
        when(subscribers.planned(any())).thenReturn(Optional.of(new FreebieDmSubscribers.Row(USER, true, Set.of(FreebieSection.XBOX, FreebieSection.SWITCH),
                "sub-" + USER, "rev", null, null, null, null, null, EnumSet.of(FreebieDmNews.Extra.GAME_PASS_LEAVING))));
        when(jobs.counted(any(), any())).thenReturn(true);
        when(jobs.submitting(any(), any(), any())).thenReturn(true);
        CacheRestAction<PrivateChannel> open = mock(CacheRestAction.class, RETURNS_SELF);
        when(open.submit()).thenReturn(CompletableFuture.completedFuture(dm));
        when(client.openPrivateChannelById(USER)).thenReturn(open);
        when(dm.getId()).thenReturn("dmchannel");
        var self = mock(SelfUser.class); when(self.getId()).thenReturn("bot"); when(client.getSelfUser()).thenReturn(self);
        var message = mock(Message.class); when(message.getId()).thenReturn("m1");
        var action = mock(MessageCreateAction.class, RETURNS_SELF);
        when(action.submit()).thenReturn(CompletableFuture.completedFuture(message));
        when(dm.sendMessage(any(MessageCreateData.class))).thenReturn(action);
        FreebieDmNews.register((kind, ref) -> Optional.of(Card.builder().text("news " + ref).build()));
        worker = new FreebieDmWorker(repository, new FreebieDmGate(), () -> true, work::add, Clock.fixed(now, ZoneOffset.UTC));
    }

    @AfterEach void reset() { FreebieDmNews.register((kind, ref) -> Optional.empty()); }

    FreebieDmJobs.Job queue(FreebieDmNews.News item) {
        when(news.find(item.id())).thenReturn(Optional.of(item));
        var job = DmTests.job(item.id(), USER, 1, false, false);
        when(jobs.claim(any(), any())).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
        return job;
    }
    void run() { worker.tick(client, shared, background); while (!work.isEmpty()) work.remove().run(); }

    @Test void anExtraAlertIsSentEvenAtTheCapAndNeverCounted() {
        when(subscribers.countToday(any(), any())).thenReturn(false); // already 5 today
        var job = queue(new FreebieDmNews.News(FreebieDmNews.extraId(FreebieDmNews.Extra.GAME_PASS_LEAVING, "wave1"),
                Optional.of(FreebieDmNews.Extra.GAME_PASS_LEAVING), FreebieSection.XBOX, false, now.plus(Duration.ofDays(7)), "console", "leaving:wave1"));
        run();
        verify(subscribers, never()).countToday(any(), any());
        verify(jobs).sent(job, "m1", now);
    }

    @Test void switchNewsCountsAndStopsAtTheCap() {
        when(subscribers.countToday(USER, now)).thenReturn(false);
        var job = queue(new FreebieDmNews.News(FreebieDmNews.switchId("abc"), Optional.empty(), FreebieSection.SWITCH, true,
                now.plus(Duration.ofDays(7)), "switch", "abc"));
        run();
        verify(subscribers).countToday(USER, now);
        verify(jobs).skipped(job, FreebieDm.Skip.DAILY_CAP, now);
        verify(dm, never()).sendMessage(any(MessageCreateData.class));
    }

    @Test void switchNewsUnderTheCapIsCountedOnceAndSent() {
        when(subscribers.countToday(USER, now)).thenReturn(true);
        var job = queue(new FreebieDmNews.News(FreebieDmNews.switchId("abc"), Optional.empty(), FreebieSection.SWITCH, true,
                now.plus(Duration.ofDays(7)), "switch", "abc"));
        run();
        verify(subscribers, times(1)).countToday(USER, now);
        verify(jobs).sent(job, "m1", now);
    }

    @Test void anExtraThePersonUntickedIsCancelled() {
        var job = queue(new FreebieDmNews.News(FreebieDmNews.extraId(FreebieDmNews.Extra.PS_PLUS_MONTHLY, "2026-12"),
                Optional.of(FreebieDmNews.Extra.PS_PLUS_MONTHLY), FreebieSection.PLAYSTATION, false, now.plus(Duration.ofDays(7)), "console", "p"));
        run();
        verify(jobs).cancelled(job, FreebieDm.Cancel.UNSUBSCRIBED, now);
        verify(dm, never()).sendMessage(any(MessageCreateData.class));
    }
}
