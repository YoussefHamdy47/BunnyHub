package org.bunnys.services;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.SelfUser;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.Deployment;
import org.bunnys.bunnynexus.activity.BotActivity;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.commands.CommandRegistry;
import org.bunnys.handler.database.MongoManager;
import org.junit.jupiter.api.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real persistence and a fake Discord boundary; no live token, database or messages. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DailyBotStatsIT {
    LocalReplicaSet replica;
    BunnyHub client;
    TextChannel channel;
    MessageCreateAction send;
    MongoManager mongo;
    Guild support;
    Message message;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void setup() {
        client = mock(BunnyHub.class);
        mongo = mock(MongoManager.class);
        var jda = mock(JDA.class);
        var self = mock(SelfUser.class);
        support = mock(Guild.class);
        channel = mock(TextChannel.class);
        send = mock(MessageCreateAction.class, RETURNS_SELF);
        message = mock(Message.class);
        var commands = mock(CommandRegistry.class);
        when(client.getJDA()).thenReturn(jda);
        when(client.getMongoManager()).thenReturn(mongo);
        when(client.getCommandRegistry()).thenReturn(commands);
        when(commands.getCommandCount()).thenReturn(12);
        when(client.getVersion()).thenReturn("4.0.0");
        when(client.getStartTime()).thenReturn(Instant.parse("2026-12-14T08:00:00Z").toEpochMilli());
        when(mongo.isConnected()).thenReturn(true);
        when(mongo.getDatabase()).thenReturn(replica.client.getDatabase("stats_" + UUID.randomUUID().toString().replace("-", "")));
        when(jda.getSelfUser()).thenReturn(self);
        when(jda.getStatus()).thenReturn(JDA.Status.CONNECTED);
        when(self.getId()).thenReturn(Deployment.PRODUCTION_APPLICATION_ID);
        when(jda.getGuilds()).thenReturn(List.of(support));
        when(jda.getGuildById(BotActivity.GUILD_ID)).thenReturn(support);
        when(support.getId()).thenReturn(BotActivity.GUILD_ID);
        when(support.getMemberCount()).thenReturn(307);
        when(support.getTextChannelById(BotActivity.CHANNEL_ID)).thenReturn(channel);
        when(channel.canTalk()).thenReturn(true);
        when(channel.sendMessage(any(MessageCreateData.class))).thenReturn(send);
        when(send.submit()).thenReturn(CompletableFuture.completedFuture(message));
        when(message.getId()).thenReturn("100000000000000001");
    }

    Clock at(String instant) { return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC); }

    @Test void onePostPerCairoDayIncludingRestartsAndLateStartup() {
        var service = new DailyBotStats();
        service.check(client, at("2026-12-14T09:59:59Z"));
        verifyNoInteractions(channel);
        service.check(client, at("2026-12-14T10:00:00Z"));
        service.check(client, at("2026-12-14T12:00:00Z"));
        new DailyBotStats().check(client, at("2026-12-14T14:00:00Z"));
        verify(channel, times(1)).sendMessage(any(MessageCreateData.class));
        service.check(client, at("2026-12-14T22:00:00Z")); // Midnight Cairo, not another report yet.
        new DailyBotStats().check(client, at("2026-12-15T18:00:00Z")); // Missed noon: catch up once.
        verify(channel, times(2)).sendMessage(any(MessageCreateData.class));
        verify(send, times(2)).setAllowedMentions(List.of());
    }

    @Test void aMissingDestinationAndAFailedSendDoNotConsumeTheDay() {
        var service = new DailyBotStats();
        var now = at("2026-12-14T10:00:00Z");
        when(channel.canTalk()).thenReturn(false);
        service.check(client, now);
        assertEquals(0, mongo.getDatabase().getCollection("BotActivityStats").countDocuments());
        when(channel.canTalk()).thenReturn(true);
        when(send.submit()).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("fake Discord failure")));
        service.check(client, now);
        when(send.submit()).thenReturn(CompletableFuture.completedFuture(message));
        service.check(client, now);
        new DailyBotStats().check(client, now);
        verify(channel, times(2)).sendMessage(any(MessageCreateData.class));
        assertEquals("2026-12-14", mongo.getDatabase().getCollection("BotActivityStats").find().first().getString("sentDay"));
    }
}
