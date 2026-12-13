package org.bunnys.bunnynexus.botapi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.bunnys.bunnynexus.settings.GuildFreebieSettings;
import org.bunnys.bunnynexus.settings.GuildSettingsView;
import org.bunnys.handler.BunnyHub;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * The Bot API's only door to JDA (docs/WEBSITE_DESIGN.md section 7.3): read-only answers, never the {@code JDA} object.
 * Channels and roles come from JDA's cache; the one REST call, a member lookup, goes through the user's own
 * {@code member-lookup} bucket (1/s, burst 3), then the shared {@code discord-rest} bucket (5/s, burst 10, at most 4 in
 * flight), times out after 3 s, and is cached 60 s per server and user, "not a member" included. The member it found
 * is kept with the answer, so the server page and the writes check that member's own permissions (audit finding 1)
 * without asking Discord again.
 */
public interface DiscordView {
    /** JDA is connected to Discord. */
    boolean connected();

    /** Servers the bot is in, from JDA's cache. */
    int serverCount();

    /** Members across the bot's servers (someone in two servers counts twice), from JDA's cache. */
    default long memberCount() { return 0; }

    record GuildInfo(String id, String name, Optional<String> icon) {}

    /** The server, when the bot is in it. */
    default Optional<GuildInfo> guild(String guildId) { return Optional.empty(); }

    /** What a live member check found (section 7.3, steps 3 and 4). */
    enum MemberCheck {
        /** A member with Manage Server, by {@link GuildFreebieSettings#canManage}. */
        MANAGER,
        NOT_MANAGER,
        NOT_MEMBER,
        /** The REST buckets or the in-flight cap said no: try again in a moment. Not cached. */
        BUSY,
        /** Discord didn't answer. Not cached. */
        UNAVAILABLE
    }

    default MemberCheck member(String guildId, String userId) { return MemberCheck.UNAVAILABLE; }

    /** The member a check in the last 60 s found (for the settings services); empty when there was none. */
    default Optional<Member> checkedMember(String guildId, String userId) { return Optional.empty(); }

    /** Everything the server page shows to this user: only channels they can see, from the shared settings code. */
    default Optional<GuildSettingsView.Snapshot> settings(String guildId, String userId) { return Optional.empty(); }

    /** Section 6.5. */
    int MEMBER_CACHE = 5_000;
    Duration MEMBER_FOR = Duration.ofSeconds(60);
    /** Audit finding 3: a member lookup gives up after this, well inside the 12 s write budget. */
    Duration MEMBER_TIMEOUT = Duration.ofSeconds(3);
    /** Section 10.2: the {@code discord-rest} bucket allows at most this many calls at once. */
    int REST_IN_FLIGHT = 4;

    /** What the cache keeps: the answer and, for a member, who they were. */
    record Found(MemberCheck check, Member member) {}

    /** Over the running bot. */
    static DiscordView of(BunnyHub client, RateLimiter limiter, Clock clock) {
        Cache<String, Found> members = Caffeine.newBuilder().maximumSize(MEMBER_CACHE)
                .expireAfterWrite(MEMBER_FOR.toNanos(), TimeUnit.NANOSECONDS).build();
        Semaphore inFlight = new Semaphore(REST_IN_FLIGHT);
        return new DiscordView() {
            JDA jda() { return client.getJDA(); }

            Guild g(String id) { JDA jda = jda(); return jda == null ? null : jda.getGuildById(id); }

            @Override public boolean connected() {
                JDA jda = jda();
                return jda != null && jda.getStatus() == JDA.Status.CONNECTED;
            }

            @Override public int serverCount() {
                JDA jda = jda();
                return jda == null ? 0 : (int) jda.getGuildCache().size();
            }

            @Override public long memberCount() {
                JDA jda = jda();
                return jda == null ? 0 : jda.getGuildCache().stream().mapToLong(Guild::getMemberCount).sum();
            }

            @Override public Optional<GuildInfo> guild(String guildId) {
                Guild guild = g(guildId);
                return guild == null ? Optional.empty() : Optional.of(new GuildInfo(guild.getId(), guild.getName(), Optional.ofNullable(guild.getIconId())));
            }

            @Override public MemberCheck member(String guildId, String userId) {
                String key = guildId + '|' + userId;
                Found cached = members.getIfPresent(key);
                if (cached != null) return cached.check();
                Guild guild = g(guildId);
                if (guild == null) return MemberCheck.UNAVAILABLE;
                if (!limiter.take(RateLimiter.Limit.MEMBER_LOOKUP, userId).allowed()) return MemberCheck.BUSY;
                if (!limiter.take(RateLimiter.Limit.DISCORD_REST, "").allowed() || !inFlight.tryAcquire()) return MemberCheck.BUSY;
                Found found;
                try {
                    // A hard 3 s: JDA's own timeout() only limits the wait in its queue, not a call already on the wire
                    // (seen live: a lookup through a slow Discord took 12 s+). Past 3 s the call is cancelled.
                    var call = guild.retrieveMemberById(userId).useCache(false).submit();
                    Member member;
                    try {
                        member = call.get(MEMBER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                    } catch (java.util.concurrent.TimeoutException slow) {
                        call.cancel(true);
                        return MemberCheck.UNAVAILABLE;
                    } catch (java.util.concurrent.ExecutionException failed) {
                        if (failed.getCause() instanceof RuntimeException r) throw r;
                        return MemberCheck.UNAVAILABLE;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return MemberCheck.UNAVAILABLE;
                    }
                    found = new Found(GuildFreebieSettings.canManage(guild, member, guildId) ? MemberCheck.MANAGER : MemberCheck.NOT_MANAGER, member);
                } catch (ErrorResponseException e) {
                    if (e.getErrorResponse() != ErrorResponse.UNKNOWN_MEMBER && e.getErrorResponse() != ErrorResponse.UNKNOWN_USER)
                        return MemberCheck.UNAVAILABLE;
                    found = new Found(MemberCheck.NOT_MEMBER, null);
                } catch (RuntimeException e) {
                    return MemberCheck.UNAVAILABLE;
                } finally {
                    inFlight.release();
                }
                members.put(key, found);
                return found.check();
            }

            @Override public Optional<Member> checkedMember(String guildId, String userId) {
                return Optional.ofNullable(members.getIfPresent(guildId + '|' + userId)).map(Found::member);
            }

            @Override public Optional<GuildSettingsView.Snapshot> settings(String guildId, String userId) {
                var member = checkedMember(guildId, userId);
                if (member.isEmpty()) { member(guildId, userId); member = checkedMember(guildId, userId); }
                // Without the member, show nothing rather than everything.
                return member.isEmpty() ? Optional.empty() : GuildSettingsView.current(g(guildId), member.get());
            }
        };
    }
}
