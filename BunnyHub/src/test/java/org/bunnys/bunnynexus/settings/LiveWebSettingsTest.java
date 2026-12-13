package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.SelfMember;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Sections 7.5 and 7.6: a website write checks {@code v} under the server's lock, runs the shared rule, and is audited
 * once per success and never on a refusal or conflict. The refusals are the shared services' own wording, as plain text.
 */
class LiveWebSettingsTest {
    static final String GUILD = "100000000000000001", CHANNEL = "200000000000000001", FOREIGN_CHANNEL = "200000000000000099",
            ROLE = "400000000000000001", MANAGED = "400000000000000002", EVERYONE = GUILD, FOREIGN_ROLE = "400000000000000099";
    static final WebSettings.Actor ADMIN = new WebSettings.Actor("300000000000000001", "Bunny Owner");

    final Guild guild = mock(Guild.class);
    final SelfMember self = mock(SelfMember.class);
    final TextChannel channel = mock(TextChannel.class);
    final Role role = mock(Role.class), managed = mock(Role.class), everyone = mock(Role.class);
    final FreebieSystem freebies = mock(FreebieSystem.class);
    final FreebieSubscriptions subscriptions = mock(FreebieSubscriptions.class);
    final DealSystem deals = mock(DealSystem.class);
    /** The admin making the change; sees, sends and mentions everywhere unless a test says otherwise. */
    final net.dv8tion.jda.api.entities.Member admin = DealAndDmSettingsTest.admin(ADMIN.userId());
    final List<WebAudit.Change> audited = Collections.synchronizedList(new ArrayList<>());
    final WebAudit.Log audit = new WebAudit.Log() {
        @Override public void record(String guildId, WebAudit.Change change) { audited.add(change); }
        @Override public List<WebAudit.Change> recent(String guildId) { return List.copyOf(audited); }
    };
    /** The server's settings version; each successful save bumps it, as a real save changes the hash. */
    final AtomicInteger version = new AtomicInteger();

    LiveWebSettings settings() {
        return new LiveWebSettings(id -> id.equals(GUILD) ? guild : null, (g, user) -> Optional.of(admin), (g, m) -> Optional.of(snapshot()),
                () -> Optional.of(freebies), () -> Optional.of(deals), audit, Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC));
    }

    GuildSettingsView.Snapshot snapshot() {
        var s = GuildSettingsView.of(GUILD, List.of(), Optional.empty(), Optional.empty(), List.of(), List.of());
        return new GuildSettingsView.Snapshot(s.guildId(), s.sections(), s.picker(), s.deals(), s.channels(), s.roles(), v(version.get()));
    }

    static String v(int n) { return String.format("%032x", n); }

    @BeforeEach void setUp() {
        when(guild.getId()).thenReturn(GUILD);
        when(guild.getSelfMember()).thenReturn(self);
        when(guild.getChannelById(StandardGuildMessageChannel.class, CHANNEL)).thenReturn(channel);
        when(guild.getRoleById(ROLE)).thenReturn(role);
        when(guild.getRoleById(MANAGED)).thenReturn(managed);
        when(guild.getRoleById(EVERYONE)).thenReturn(everyone);
        when(channel.getId()).thenReturn(CHANNEL);
        when(channel.getName()).thenReturn("staff");
        when(channel.getAsMention()).thenReturn("<#" + CHANNEL + ">");
        when(guild.getGuildChannelById(CHANNEL)).thenReturn(channel);
        for (Role r : List.of(role, managed, everyone)) { when(r.getGuild()).thenReturn(guild); when(r.isMentionable()).thenReturn(true); }
        when(role.getId()).thenReturn(ROLE);
        when(managed.getId()).thenReturn(MANAGED);
        when(managed.isManaged()).thenReturn(true);
        when(managed.getAsMention()).thenReturn("<@&" + MANAGED + ">");
        when(managed.getName()).thenReturn("BunnyNexus");
        when(guild.getRoleById(MANAGED)).thenReturn(managed);
        when(everyone.isPublicRole()).thenReturn(true);
        canPost(true);
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_HISTORY))).thenReturn(true);
        when(freebies.subscriptions()).thenReturn(subscriptions);
        when(subscriptions.setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any()))
                .thenAnswer(a -> { version.incrementAndGet(); return FreebieSubscriptions.SaveResult.CREATED; });
        when(freebies.catchUpChannel(anyString(), anyString(), any())).thenReturn(new FreebieSystem.CatchUp(2, 2));
    }

    void canPost(boolean yes) {
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_SEND), eq(Permission.MESSAGE_EMBED_LINKS)))
                .thenReturn(yes);
    }

    WebSettings.SectionChange change(String channelId, String roleId) {
        return new WebSettings.SectionChange(FreebieSection.MAJOR_PC, channelId, Optional.ofNullable(roleId), Set.of(FreebieStore.EPIC),
                false, 6, true, FreebieCatchUp.AUTO);
    }

    @Test void aSaveRunsTheSharedRuleQueuesTheCatchUpAndIsAuditedOnce() {
        var outcome = settings().saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE));
        var done = assertInstanceOf(WebSettings.Done.class, outcome);
        assertTrue(done.summary().startsWith("Major PC launchers now posts Epic Games Store in #staff"), done.summary());
        assertTrue(done.summary().contains("Posting 2 current free game(s) in #staff shortly."), "catch-up queued on the sender: " + done.summary());
        assertFalse(done.summary().contains("**") || done.summary().contains("<#"), "plain text");
        assertEquals(v(1), done.after().version(), "the settings after the save");
        verify(freebies).catchUpChannel(eq(GUILD), eq(CHANNEL), any());
        assertEquals(1, audited.size());
        var c = audited.getFirst();
        assertEquals(List.of(ADMIN.userId(), ADMIN.name(), "free-games.save", done.summary()), List.of(c.userId(), c.name(), c.action(), c.summary()));
    }

    @Test void aStaleVersionRunsNothingAndIsNotAudited() {
        var outcome = settings().saveSection(GUILD, v(7), ADMIN, change(CHANNEL, ROLE));
        assertEquals(v(0), assertInstanceOf(WebSettings.Conflict.class, outcome).current().version());
        verifyNoInteractions(subscriptions);
        assertTrue(audited.isEmpty());
    }

    @Test void discordRuleRefusalsUseTheSharedWordingAndAreNotAudited() {
        var s = settings();
        assertEquals("Pick a channel for Major PC launchers, or untick every launcher to turn it off.",
                refusal(s.saveSection(GUILD, v(0), ADMIN, change(FOREIGN_CHANNEL, null))), "another server's channel: the section form's own wording");
        assertEquals(GuildFreebieSettings.NO_SUCH_ROLE, refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, FOREIGN_ROLE))), "another server's role");
        assertEquals("Pick a specific role; @everyone pings are not allowed.", refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, EVERYONE))));
        assertEquals("@BunnyNexus belongs to an app, so it can't be a ping role. Pick another role.",
                refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, MANAGED))));
        canPost(false);
        assertEquals("I need View Channel, Send Messages and Embed Links in #staff.", refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, null))));
        assertEquals(GuildFreebieSettings.NO_SUCH_CHANNEL, refusal(s.postRolePicker(GUILD, v(0), ADMIN, FOREIGN_CHANNEL)));
        assertEquals(GuildFreebieSettings.NO_SUCH_ROLE, refusal(s.launcherPing(GUILD, v(0), ADMIN, FreebieStore.EPIC, Optional.of(FOREIGN_ROLE))));
        assertEquals(GuildFreebieSettings.NO_SUCH_CHANNEL, refusal(s.saveDealsBoard(GUILD, v(0), ADMIN,
                new WebSettings.DealsChange(FOREIGN_CHANNEL, DealRepository.Style.POSTS, Optional.empty(), Set.of(), 24))));
        verify(subscriptions, never()).setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any());
        assertTrue(audited.isEmpty());
    }

    static String refusal(WebSettings.Outcome outcome) { return assertInstanceOf(WebSettings.Refused.class, outcome).reason(); }

    @Test void twoWritesWithTheSameVersionExactlyOneSucceeds() throws Exception {
        var s = settings();
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<WebSettings.Outcome>> results = new ArrayList<>();
        for (int i = 0; i < writers; i++)
            results.add(pool.submit(() -> { start.await(); return s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE)); }));
        start.countDown();
        int done = 0, conflicts = 0;
        for (var f : results) {
            var o = f.get(10, TimeUnit.SECONDS);
            if (o instanceof WebSettings.Done) done++;
            if (o instanceof WebSettings.Conflict) conflicts++;
        }
        pool.shutdownNow();
        assertEquals(1, done);
        assertEquals(writers - 1, conflicts);
        assertEquals(1, audited.size());
    }

    @Test void startingSystemsOrAnUnknownServerAreUnavailable() {
        var starting = new LiveWebSettings(id -> guild, (g, u) -> Optional.of(admin), (g, m) -> Optional.empty(), Optional::empty, Optional::empty, audit, Clock.systemUTC());
        assertInstanceOf(WebSettings.Unavailable.class, starting.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE)));
        assertInstanceOf(WebSettings.Unavailable.class, settings().saveSection("100000000000000002", v(0), ADMIN, change(CHANNEL, ROLE)));
        var noDeals = new LiveWebSettings(id -> guild, (g, u) -> Optional.of(admin), (g, m) -> Optional.of(snapshot()), () -> Optional.of(freebies), Optional::empty, audit, Clock.systemUTC());
        var noMember = new LiveWebSettings(id -> guild, (g, u) -> Optional.empty(), (g, m) -> Optional.of(snapshot()), () -> Optional.of(freebies), Optional::empty, audit, Clock.systemUTC());
        assertEquals(LiveWebSettings.NO_ANSWER, assertInstanceOf(WebSettings.Unavailable.class, noMember.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE))).message());
        assertInstanceOf(WebSettings.Unavailable.class, noDeals.turnOffDealsBoard(GUILD, v(0), ADMIN));
        assertTrue(audited.isEmpty());
    }
    // ---- audit findings 1, 4 and 12 ----

    @Test void aChannelOrRoleTheAdminCantUseIsRefusedAsInDiscord() {
        var s = settings();
        when(admin.hasPermission(channel, Permission.VIEW_CHANNEL)).thenReturn(false);
        assertEquals(GuildFreebieSettings.NO_SUCH_CHANNEL, refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, null))),
                "a channel hidden from the admin: the same answer as one that doesn't exist");
        assertEquals(GuildFreebieSettings.NO_SUCH_CHANNEL, refusal(s.postRolePicker(GUILD, v(0), ADMIN, CHANNEL)));
        when(admin.hasPermission(channel, Permission.VIEW_CHANNEL)).thenReturn(true);
        when(admin.hasPermission(channel, Permission.MESSAGE_SEND)).thenReturn(false);
        assertEquals("You need Send Messages in #staff yourself to choose it.", refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, null))));
        when(admin.hasPermission(channel, Permission.MESSAGE_SEND)).thenReturn(true);
        when(role.isMentionable()).thenReturn(false);
        when(role.getAsMention()).thenReturn("<@&" + ROLE + ">");
        when(role.getName()).thenReturn("Quiet");
        when(guild.getRoleById(ROLE)).thenReturn(role);
        when(self.hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_MENTION_EVERYONE))).thenReturn(true);
        when(admin.hasPermission(any(GuildChannel.class), eq(Permission.MESSAGE_MENTION_EVERYONE))).thenReturn(false);
        assertEquals("You can't ping @Quiet yourself, so you can't make it a ping role. Pick a role you can mention.",
                refusal(s.saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE))), "the bot could ping it, the admin couldn't");
        verify(subscriptions, never()).setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any());
        assertTrue(audited.isEmpty());
    }

    @Test void aNoOpIsDoneButNotAudited() {
        when(subscriptions.clearSection(GUILD, FreebieSection.MAJOR_PC)).thenReturn(0L);
        var done = assertInstanceOf(WebSettings.Done.class, settings().turnOffSection(GUILD, v(0), ADMIN, FreebieSection.MAJOR_PC));
        assertEquals("Major PC launchers was already off.", done.summary());
        assertTrue(audited.isEmpty(), "nothing changed, so nothing pushes real changes out of the last 10");
        when(subscriptions.clearSection(GUILD, FreebieSection.MAJOR_PC)).thenReturn(2L);
        settings().turnOffSection(GUILD, v(0), ADMIN, FreebieSection.MAJOR_PC);
        assertEquals(1, audited.size());
    }

    @Test void discordFailingPartwayReportsWhatWasMadeAndAuditsIt() {
        var made = mock(TextChannel.class);
        when(made.getId()).thenReturn("200000000000000077");
        when(made.getName()).thenReturn("free-games");
        List<GuildChannel> channels = new ArrayList<>();
        when(guild.getChannels()).thenAnswer(a -> List.copyOf(channels));
        when(guild.getRoles()).thenReturn(List.of());
        doAnswer(a -> {
            channels.add(made);                       // Discord made the channel, then stopped answering
            throw new net.dv8tion.jda.api.exceptions.HttpException("Discord stopped answering");
        }).when(subscriptions).setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any());
        var failed = assertInstanceOf(WebSettings.DiscordFailed.class, settings().saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE)));
        assertTrue(failed.message().contains("Created so far: #free-games"), failed.message());
        assertTrue(failed.current().isPresent(), "the settings now come back");
        assertEquals(1, audited.size());
        assertEquals("free-games.save.partial", audited.getFirst().action());

        audited.clear();
        channels.clear();
        doThrow(new net.dv8tion.jda.api.exceptions.HttpException("down"))
                .when(subscriptions).setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any());
        var nothing = assertInstanceOf(WebSettings.DiscordFailed.class, settings().saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE)));
        assertTrue(nothing.message().contains("Nothing new was created"), nothing.message());
        assertTrue(audited.isEmpty(), "nothing made, nothing saved: nothing to audit");

        doThrow(new IllegalStateException("a bug of ours"))
                .when(subscriptions).setSection(anyString(), any(), anyString(), any(), any(), anyBoolean(), any(), any(), anyString(), any());
        assertThrows(IllegalStateException.class, () -> settings().saveSection(GUILD, v(0), ADMIN, change(CHANNEL, ROLE)),
                "our own bugs stay 500s, not \"Discord stopped answering\"");
    }
}
