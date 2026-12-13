package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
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
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * {@link WebSettings} over the running bot. Each write, for one server at a time (a striped lock, so two writes with
 * the same {@code v} can't both pass the check): find the admin as a member, read the settings as they may see them,
 * compare {@code v} (409 when it changed), run the same shared service the Discord control runs, as that member (so the
 * channels and roles they name must be ones they can use themselves, audit finding 1), record the change in
 * {@link WebAudit} when something changed, read the settings again. Side effects are the shared services' own:
 * catch-up posts are queued on the freebie sender, board updates run on the deals executor.
 *
 * <p>When Discord fails partway (audit finding 4), what was made so far is reported and audited, and the write answers
 * {@link DiscordFailed}; trying again reuses what exists. Blocking (MongoDB, and Discord for the actions that create
 * things); called from a Bot API handler thread, which is never interrupted (finding 3).
 */
public final class LiveWebSettings implements WebSettings {
    static final int STRIPES = 64;
    /** How long a write waits for another write to the same server to finish before answering "busy" (audit finding 3). */
    static final Duration LOCK_WAIT = Duration.ofSeconds(2);
    static final String STARTING = "Free-game alerts are starting. Try again in a few seconds.";
    static final String BUSY = "Another change to this server is still running. Try again in a few seconds.";
    static final String NO_ANSWER = "Discord didn't answer. Try again in a few seconds.";

    private final Function<String, Guild> guilds;
    private final BiFunction<Guild, String, Optional<Member>> members;
    private final BiFunction<Guild, Member, Optional<GuildSettingsView.Snapshot>> read;
    private final Supplier<Optional<FreebieSystem>> freebies;
    private final Supplier<Optional<DealSystem>> deals;
    private final WebAudit.Log audit;
    private final Clock clock;
    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];

    /**
     * @param members the admin as a member of the server (the live access check just found them); empty when Discord
     *                didn't answer
     * @param read    the server's settings as that member may see them; empty while the systems are starting
     */
    LiveWebSettings(Function<String, Guild> guilds, BiFunction<Guild, String, Optional<Member>> members,
                    BiFunction<Guild, Member, Optional<GuildSettingsView.Snapshot>> read, Supplier<Optional<FreebieSystem>> freebies,
                    Supplier<Optional<DealSystem>> deals, WebAudit.Log audit, Clock clock) {
        this.guilds = guilds; this.members = members; this.read = read; this.freebies = freebies; this.deals = deals; this.audit = audit;
        this.clock = clock;
        for (int i = 0; i < STRIPES; i++) locks[i] = new ReentrantLock(true);
    }

    /** @param members the member the Bot API's live access check found, by server and user id */
    public static LiveWebSettings of(Supplier<JDA> jda, BiFunction<String, String, Optional<Member>> members, WebAudit.Log audit, Clock clock) {
        return new LiveWebSettings(id -> Optional.ofNullable(jda.get()).map(j -> j.getGuildById(id)).orElse(null),
                (guild, userId) -> members.apply(guild.getId(), userId), GuildSettingsView::current, FreebieSystem::current, DealSystem::current,
                audit, clock);
    }

    /** Thrown inside a write when it can't run now; becomes {@link Unavailable}. */
    private static final class NotNow extends RuntimeException {
        NotNow(String message) { super(message, null, false, false); }
    }

    /** One write: member, lock, {@code v}, the shared service ({@code work}), audit. {@code action} is the audit code. */
    Outcome run(String guildId, String v, Actor actor, String action, BiFunction<Guild, Member, SettingResult> work) {
        Guild guild = guilds.apply(guildId);
        if (guild == null) return new Unavailable("BunnyNexus can't see this server right now. Try again in a few seconds.");
        Member member;
        try {
            member = members.apply(guild, actor.userId()).orElse(null);
        } catch (RuntimeException e) {
            member = null;
        }
        if (member == null) return new Unavailable(NO_ANSWER);
        ReentrantLock lock = locks[Math.floorMod(guildId.hashCode(), STRIPES)];
        try {
            if (!lock.tryLock(LOCK_WAIT.toMillis(), TimeUnit.MILLISECONDS)) return new Unavailable(BUSY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Unavailable(BUSY);
        }
        try {
            var before = read.apply(guild, member);
            if (before.isEmpty()) return new Unavailable(STARTING);
            if (!before.get().version().equals(v)) return new Conflict(before.get());
            Set<String> channelsBefore = ids(guild.getChannels()), rolesBefore = roleIds(guild);
            SettingResult result;
            try {
                result = work.apply(guild, member);
            } catch (NotNow e) {
                return new Unavailable(e.getMessage());
            } catch (RuntimeException failure) {
                if (!fromDiscord(failure)) throw failure;
                return partial(guild, member, actor, action, before.get(), channelsBefore, rolesBefore, failure);
            }
            if (result instanceof SettingResult.Refused refused) return new Refused(GuildSettingsView.plain(guild, refused.reason()));
            String summary = GuildSettingsView.plain(guild, result.text());
            // Audit finding 12: "was already off" and other no-ops are not changes, so they don't push real ones out of the 10 shown.
            if (!(result instanceof SettingResult.Saved saved) || saved.changed()) record(guildId, actor, action, summary);
            return new Done(summary, read.apply(guild, member).orElse(before.get()));
        } finally {
            lock.unlock();
        }
    }

    /** Best-effort (section 7.6): a failed audit line is logged and the change stands. */
    private void record(String guildId, Actor actor, String action, String summary) {
        try {
            audit.record(guildId, new WebAudit.Change(clock.instant(), actor.userId(), actor.name(), action, summary));
        } catch (RuntimeException failure) {
            BunnyLog.warning("[BotApi] Audit not written for " + action + " | " + FailureDiagnostics.describe(failure));
        }
    }

    /** Discord failed partway: say what exists now, audit it when anything was made or saved. */
    private Outcome partial(Guild guild, Member member, Actor actor, String action, GuildSettingsView.Snapshot before, Set<String> channelsBefore,
                            Set<String> rolesBefore, RuntimeException failure) {
        BunnyLog.warning("[BotApi] Discord failed during " + action + " | " + FailureDiagnostics.describe(failure));
        List<String> made = new ArrayList<>();
        guild.getChannels().stream().filter(c -> !channelsBefore.contains(c.getId())).map(c -> "#" + c.getName()).forEach(made::add);
        guild.getRoles().stream().filter(r -> !rolesBefore.contains(r.getId())).map(r -> "@" + r.getName()).forEach(made::add);
        Optional<GuildSettingsView.Snapshot> after;
        try {
            after = read.apply(guild, member);
        } catch (RuntimeException e) {
            after = Optional.empty();
        }
        boolean saved = after.map(a -> !a.version().equals(before.version())).orElse(false);
        String message = "Discord stopped answering partway. " + (made.isEmpty() ? "Nothing new was created" : "Created so far: " + String.join(", ", made))
                + (saved ? "; some settings were saved (shown here)." : "; no settings were changed.")
                + " Try again in a moment: what exists now is reused.";
        if (!made.isEmpty() || saved) record(guild.getId(), actor, action + ".partial", message);
        return new DiscordFailed(message, after);
    }

    /** A failure from talking to Discord (an error answer, a timeout, a dropped request), not a bug in our code. */
    static boolean fromDiscord(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getClass().getName().startsWith("net.dv8tion.jda.")) return true;
            if (t instanceof TimeoutException || t instanceof CancellationException || t instanceof java.io.IOException) return true;
            if (!(t instanceof CompletionException) && t.getCause() == null) return false;
        }
        return false;
    }

    private static Set<String> ids(List<? extends GuildChannel> channels) {
        return channels.stream().map(GuildChannel::getId).collect(Collectors.toSet());
    }

    private static Set<String> roleIds(Guild guild) { return guild.getRoles().stream().map(Role::getId).collect(Collectors.toSet()); }

    private FreebieSystem freebies() { return freebies.get().orElseThrow(() -> new NotNow(STARTING)); }

    private DealSystem deals() { return deals.get().orElseThrow(() -> new NotNow("Deals are not available right now. Try again later.")); }

    /** {@code roleId}'s role in this server; a refusal when the id isn't one. */
    private static Optional<Optional<Role>> role(Guild guild, Optional<String> roleId) {
        if (roleId.isEmpty()) return Optional.of(Optional.empty());
        Role role = guild.getRoleById(roleId.get());
        return role == null ? Optional.empty() : Optional.of(Optional.of(role));
    }

    @Override public Outcome saveSection(String guildId, String v, Actor actor, SectionChange c) {
        return run(guildId, v, actor, "free-games.save", (guild, member) -> {
            var system = freebies();
            var role = role(guild, c.roleId());
            if (role.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, c.channelId());
            var subscriptions = system.subscriptions();
            // New for this section = the channel had none of the section's launchers before this save (as the Discord form).
            boolean fresh = channel == null || subscriptions.forGuild(guildId).stream()
                    .noneMatch(s -> s.channelId().equals(channel.getId()) && s.store().section() == c.section());
            var saved = GuildFreebieSettings.saveSection(guild, c.section(), channel, role.get(), c.launchers(), c.keepLauncherPings(),
                    c.reminderHours(), c.reminderPing(), member, subscriptions);
            if (!(saved.result() instanceof SettingResult.Saved ok) || saved.channelId().isEmpty() || !c.post().resolve(fresh)) return saved.result();
            // Only queued here; the posts go out on the freebie sender at catch-up priority.
            var catchUp = system.catchUpChannel(guildId, saved.channelId().get(), saved.stores()::contains);
            String posted = FreebieCatchUp.reply(catchUp, "<#" + saved.channelId().get() + ">").replace("📤 ", "");
            return new SettingResult.Saved(ok.summary() + "\n" + posted, ok.changed());
        });
    }

    @Override public Outcome turnOffSection(String guildId, String v, Actor actor, FreebieSection section) {
        return run(guildId, v, actor, "free-games.off", (guild, member) -> GuildFreebieSettings.saveSection(guild, section, null, Optional.empty(),
                Set.of(), false, null, null, member, freebies().subscriptions()).result());
    }

    @Override public Outcome launcherPing(String guildId, String v, Actor actor, FreebieStore launcher, Optional<String> roleId) {
        return run(guildId, v, actor, "free-games.launcher-ping", (guild, member) -> {
            var subscriptions = freebies().subscriptions();
            var role = role(guild, roleId);
            if (role.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
            return GuildFreebieSettings.setLauncherPing(guild, launcher, role.get(), member, subscriptions);
        });
    }

    @Override public Outcome postRolePicker(String guildId, String v, Actor actor, String channelId) {
        return run(guildId, v, actor, "role-picker.post", (guild, member) -> {
            var subscriptions = freebies().subscriptions();
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, channelId);
            if (channel == null) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_CHANNEL);
            return GuildFreebieSettings.postRolePicker(guild, member, channel, subscriptions);
        });
    }

    @Override public Outcome saveDealsBoard(String guildId, String v, Actor actor, DealsChange c) {
        return run(guildId, v, actor, "deals-board.save", (guild, member) -> {
            var system = deals();
            var role = role(guild, c.roleId());
            if (role.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
            Map<org.bunnys.bunnynexus.deals.DealStore, Optional<Role>> consoles = new EnumMap<>(org.bunnys.bunnynexus.deals.DealStore.class);
            for (var entry : c.consoleRoles().entrySet()) {
                var consoleRole = role(guild, entry.getValue());
                if (consoleRole.isEmpty()) return new SettingResult.Refused(GuildFreebieSettings.NO_SUCH_ROLE);
                consoles.put(entry.getKey(), consoleRole.get());
            }
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, c.channelId());
            return DealBoardSettings.save(guild, channel, role.get(), consoles, c.pingStores(), c.pingEveryHours(), c.style(), member, system);
        });
    }

    @Override public Outcome turnOffDealsBoard(String guildId, String v, Actor actor) {
        return run(guildId, v, actor, "deals-board.off", (guild, member) -> DealBoardSettings.turnOff(guild, actor.userId(), deals()));
    }

    @Override public Outcome dealsAutoSetup(String guildId, String v, Actor actor) {
        return run(guildId, v, actor, "deals-board.auto-setup", (guild, member) -> DealBoardSettings.autoSetup(guild, member, deals()));
    }

    @Override public Outcome setUpEverything(String guildId, String v, Actor actor, boolean reuseExisting) {
        return run(guildId, v, actor, "setup-everything", (guild, member) -> {
            var system = freebies();
            // Discord asks which existing free-game channels and roles to use, all ticked by default; the website's
            // answer is all of them or none.
            var found = FreebieExistingSetup.scan(guild, EnumSet.allOf(FreebieSection.class), false);
            var picked = FreebieExistingSetup.select(found, reuseExisting ? FreebieExistingSetup.all(found) : Set.of());
            return GuildFreebieSettings.setUpEverything(guild, member, system.subscriptions(), picked, system, deals.get());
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
