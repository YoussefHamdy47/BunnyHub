package org.bunnys.bunnynexus.botapi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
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
 * Channels and roles come from JDA's cache; the one REST call, a member lookup, goes through the {@code discord-rest}
 * bucket (5/s, burst 10, at most 4 in flight) and is cached 60 s per server and user, "not a member" included.
 */
public interface DiscordView {
    /** JDA is connected to Discord. */
    boolean connected();

    /** Servers the bot is in, from JDA's cache. */
    int serverCount();

    record GuildInfo(String id, String name, Optional<String> icon) {}

    /** The server, when the bot is in it. */
    default Optional<GuildInfo> guild(String guildId) { return Optional.empty(); }

    /** What a live member check found (section 7.3, steps 3 and 4). */
    enum MemberCheck {
        /** A member with Manage Server, by {@link GuildFreebieSettings#canManage}. */
        MANAGER,
        NOT_MANAGER,
        NOT_MEMBER,
        /** The REST bucket or the in-flight cap said no: try again in a moment. Not cached. */
        BUSY,
        /** Discord didn't answer. Not cached. */
        UNAVAILABLE
    }

    default MemberCheck member(String guildId, String userId) { return MemberCheck.UNAVAILABLE; }

    /** Everything the server page shows, from the shared settings code. */
    default Optional<GuildSettingsView.Snapshot> settings(String guildId) { return Optional.empty(); }

    /** Section 6.5. */
    int MEMBER_CACHE = 5_000;
    Duration MEMBER_FOR = Duration.ofSeconds(60);
    /** Section 10.2: the {@code discord-rest} bucket allows at most this many calls at once. */
    int REST_IN_FLIGHT = 4;

    /** Over the running bot. */
    static DiscordView of(BunnyHub client, RateLimiter limiter, Clock clock) {
        Cache<String, MemberCheck> members = Caffeine.newBuilder().maximumSize(MEMBER_CACHE)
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

            @Override public Optional<GuildInfo> guild(String guildId) {
                Guild guild = g(guildId);
                return guild == null ? Optional.empty() : Optional.of(new GuildInfo(guild.getId(), guild.getName(), Optional.ofNullable(guild.getIconId())));
            }

            @Override public MemberCheck member(String guildId, String userId) {
                String key = guildId + '|' + userId;
                MemberCheck cached = members.getIfPresent(key);
                if (cached != null) return cached;
                Guild guild = g(guildId);
                if (guild == null) return MemberCheck.UNAVAILABLE;
                if (!limiter.take(RateLimiter.Limit.DISCORD_REST, "").allowed() || !inFlight.tryAcquire()) return MemberCheck.BUSY;
                MemberCheck check;
                try {
                    Member member = guild.retrieveMemberById(userId).useCache(false).timeout(10, TimeUnit.SECONDS).complete();
                    check = GuildFreebieSettings.canManage(guild, member, guildId) ? MemberCheck.MANAGER : MemberCheck.NOT_MANAGER;
                } catch (ErrorResponseException e) {
                    if (e.getErrorResponse() != ErrorResponse.UNKNOWN_MEMBER && e.getErrorResponse() != ErrorResponse.UNKNOWN_USER)
                        return MemberCheck.UNAVAILABLE;
                    check = MemberCheck.NOT_MEMBER;
                } catch (RuntimeException e) {
                    return MemberCheck.UNAVAILABLE;
                } finally {
                    inFlight.release();
                }
                members.put(key, check);
                return check;
            }

            @Override public Optional<GuildSettingsView.Snapshot> settings(String guildId) {
                Guild guild = g(guildId);
                var freebies = FreebieSystem.current();
                if (guild == null || freebies.isEmpty()) return Optional.empty();
                var subscriptions = freebies.get().subscriptions();
                var board = DealSystem.current().flatMap(d -> d.repository().board(guildId));
                return Optional.of(GuildSettingsView.read(guild, subscriptions.forGuild(guildId), subscriptions.rolePickers().find(guildId), board));
            }
        };
    }
}
