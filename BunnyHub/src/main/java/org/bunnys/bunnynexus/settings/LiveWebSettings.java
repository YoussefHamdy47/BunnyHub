package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.commands.freebies.FreebieExistingSetup;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@link WebSettings} over the running bot. Each write, for one server at a time (a striped lock, so two writes with
 * the same {@code v} can't both pass the check): read the settings, compare {@code v} (409 when it changed), run the
 * same shared service the Discord control runs, record the change in {@link WebAudit}, read the settings again.
 * Side effects are the shared services' own: catch-up posts are queued on the freebie sender, board updates run on the
 * deals executor and the role picker is edited through JDA's queue, never on the caller's thread.
 *
 * <p>Blocking (MongoDB, and Discord for the actions that create things); called from a Bot API handler thread.
 */
public final class LiveWebSettings implements WebSettings {
    static final int STRIPES = 64;
    /** How long a write waits for another write to the same server to finish before answering "busy". */
    static final Duration LOCK_WAIT = Duration.ofSeconds(5);
    /** A member lookup for the actions that act as the admin (role picker, auto-setup). */
    static final Duration MEMBER_TIMEOUT = Duration.ofSeconds(10);
    static final String STARTING = "Free-game alerts are starting. Try again in a few seconds.";
    static final String BUSY = "Another change to this server is still running. Try again in a few seconds.";

    private final Function<String, Guild> guilds;
    private final Function<Guild, Optional<GuildSettingsView.Snapshot>> read;
    private final Supplier<Optional<FreebieSystem>> freebies;
    private final Supplier<Optional<DealSystem>> deals;
    private final WebAudit.Log audit;
    private final Clock clock;
    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];

    LiveWebSettings(Function<String, Guild> guilds, Function<Guild, Optional<GuildSettingsView.Snapshot>> read,
                    Supplier<Optional<FreebieSystem>> freebies, Supplier<Optional<DealSystem>> deals, WebAudit.Log audit, Clock clock) {
        this.guilds = guilds; this.read = read; this.freebies = freebies; this.deals = deals; this.audit = audit; this.clock = clock;
        for (int i = 0; i < STRIPES; i++) locks[i] = new ReentrantLock(true);
    }

    public static LiveWebSettings of(Supplier<JDA> jda, WebAudit.Log audit, Clock clock) {
        return new LiveWebSettings(id -> Optional.ofNullable(jda.get()).map(j -> j.getGuildById(id)).orElse(null), GuildSettingsView::current,
                FreebieSystem::current, DealSystem::current, audit, clock);
    }

    /** Thrown inside a write when it can't run now; becomes {@link Unavailable}. */
    private static final class NotNow extends RuntimeException {
        NotNow(String message) { super(message, null, false, false); }
    }

    /**
     * One write: lock, {@code v}, the shared service ({@code work}), audit. {@code action} is the audit code.
     */
    Outcome run(String guildId, String v, Actor actor, String action, Function<Guild, SettingResult> work) {
        Guild guild = guilds.apply(guildId);
        if (guild == null) return new Unavailable("BunnyNexus can't see this server right now. Try again in a few seconds.");
        ReentrantLock lock = locks[Math.floorMod(guildId.hashCode(), STRIPES)];
        try {
            if (!lock.tryLock(LOCK_WAIT.toMillis(), TimeUnit.MILLISECONDS)) return new Unavailable(BUSY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Unavailable(BUSY);
        }
        try {
            var before = read.apply(guild);
            if (before.isEmpty()) return new Unavailable(STARTING);
            if (!before.get().version().equals(v)) return new Conflict(before.get());
            SettingResult result;
            try {
                result = work.apply(guild);
            } catch (NotNow e) {
                return new Unavailable(e.getMessage());
            }
            if (result instanceof SettingResult.Refused refused) return new Refused(GuildSettingsView.plain(guild, refused.reason()));
            String summary = GuildSettingsView.plain(guild, result.text());
            try {
                audit.record(guildId, new WebAudit.Change(clock.instant(), actor.userId(), actor.name(), action, summary));
            } catch (RuntimeException failure) {
                BunnyLog.warning("[BotApi] Audit not written for " + action + " | " + FailureDiagnostics.describe(failure));
            }
            return new Done(summary, read.apply(guild).orElse(before.get()));
        } finally {
            lock.unlock();
        }
    }

    private FreebieSystem freebies() { return freebies.get().orElseThrow(() -> new NotNow(STARTING)); }

    private DealSystem deals() { return deals.get().orElseThrow(() -> new NotNow("Deals are not available right now. Try again later.")); }

    /** {@code roleId}'s role in this server; a refusal when the id isn't one. */
    private static Optional<Optional<Role>> role(Guild guild, Optional<String> roleId) {
        if (roleId.isEmpty()) return Optional.of(Optional.empty());
        Role role = guild.getRoleById(roleId.get());
        return role == null ? Optional.empty() : Optional.of(Optional.of(role));
    }

    /** The admin as a member, for actions that hand out roles or create channels on their behalf. */
    private static Member member(Guild guild, String userId) {
        try {
            return guild.retrieveMemberById(userId).timeout(MEMBER_TIMEOUT.toSeconds(), TimeUnit.SECONDS).complete();
        } catch (RuntimeException e) {
            throw new NotNow("Discord didn't answer. Try again in a few seconds.");
        }
    }

    @Override public Outcome saveSection(String guildId, String v, Actor actor, SectionChange c) {
        return run(guildId, v, actor, "free-games.save", guild -> {
            var system = freebies();
            var role = role(guild, c.roleId());
            if (role.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, c.channelId());
            var subscriptions = system.subscriptions();
            // New for this section = the channel had none of the section's launchers before this save (as the Discord form).
            boolean fresh = channel == null || subscriptions.forGuild(guildId).stream()
                    .noneMatch(s -> s.channelId().equals(channel.getId()) && s.store().section() == c.section());
            var saved = GuildFreebieSettings.saveSection(guild, c.section(), channel, role.get(), c.launchers(), c.keepLauncherPings(),
                    c.reminderHours(), c.reminderPing(), actor.userId(), subscriptions);
            if (!(saved.result() instanceof SettingResult.Saved ok) || saved.channelId().isEmpty() || !c.post().resolve(fresh)) return saved.result();
            // Only queued here; the posts go out on the freebie sender at catch-up priority.
            var catchUp = system.catchUpChannel(guildId, saved.channelId().get(), saved.stores()::contains);
            String posted = FreebieCatchUp.reply(catchUp, "<#" + saved.channelId().get() + ">").replace("📤 ", "");
            return new SettingResult.Saved(ok.summary() + "\n" + posted, ok.changed());
        });
    }

    @Override public Outcome turnOffSection(String guildId, String v, Actor actor, FreebieSection section) {
        return run(guildId, v, actor, "free-games.off", guild -> GuildFreebieSettings.saveSection(guild, section, null, Optional.empty(),
                Set.of(), false, null, null, actor.userId(), freebies().subscriptions()).result());
    }

    @Override public Outcome launcherPing(String guildId, String v, Actor actor, FreebieStore launcher, Optional<String> roleId) {
        return run(guildId, v, actor, "free-games.launcher-ping", guild -> {
            var subscriptions = freebies().subscriptions();
            var role = role(guild, roleId);
            if (role.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
            return GuildFreebieSettings.setLauncherPing(guild, launcher, role.get(), actor.userId(), subscriptions);
        });
    }

    @Override public Outcome postRolePicker(String guildId, String v, Actor actor, String channelId) {
        return run(guildId, v, actor, "role-picker.post", guild -> {
            var subscriptions = freebies().subscriptions();
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, channelId);
            if (channel == null) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_CHANNEL);
            return GuildFreebieSettings.postRolePicker(guild, member(guild, actor.userId()), channel, subscriptions);
        });
    }

    @Override public Outcome saveDealsBoard(String guildId, String v, Actor actor, DealsChange c) {
        return run(guildId, v, actor, "deals-board.save", guild -> {
            var system = deals();
            var role = role(guild, c.roleId());
            if (role.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, c.channelId());
            return DealBoardSettings.save(guild, channel, role.get(), c.pingStores(), c.pingEveryHours(), c.style(), actor.userId(), system);
        });
    }

    @Override public Outcome turnOffDealsBoard(String guildId, String v, Actor actor) {
        return run(guildId, v, actor, "deals-board.off", guild -> DealBoardSettings.turnOff(guild, actor.userId(), deals()));
    }

    @Override public Outcome dealsAutoSetup(String guildId, String v, Actor actor) {
        return run(guildId, v, actor, "deals-board.auto-setup", guild -> {
            var system = deals();
            return DealBoardSettings.autoSetup(guild, member(guild, actor.userId()), system);
        });
    }

    @Override public Outcome setUpEverything(String guildId, String v, Actor actor, boolean reuseExisting) {
        return run(guildId, v, actor, "setup-everything", guild -> {
            var system = freebies();
            Member admin = member(guild, actor.userId());
            // Discord asks which existing free-game channels and roles to use, all ticked by default; the website's
            // answer is all of them or none.
            var found = FreebieExistingSetup.scan(guild, EnumSet.allOf(FreebieSection.class), false);
            var picked = FreebieExistingSetup.select(found, reuseExisting ? FreebieExistingSetup.all(found) : Set.of());
            return GuildFreebieSettings.setUpEverything(guild, admin, system.subscriptions(), picked, system, deals.get());
        });
    }

    @Override public List<WebAudit.Change> recent(String guildId) {
        try {
            return audit.recent(guildId);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[BotApi] Audit not read | " + FailureDiagnostics.describe(failure));
            return List.of();
        }
    }
}
