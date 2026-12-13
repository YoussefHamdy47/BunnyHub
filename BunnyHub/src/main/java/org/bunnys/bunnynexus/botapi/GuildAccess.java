package org.bunnys.bunnynexus.botapi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.bunnys.bunnynexus.accounts.WebSessions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Who may see or change a server (docs/WEBSITE_DESIGN.md section 7.3), checked live for every {@code /guilds/{guildId}}
 * request: (1) the server is in the session's login list and wasn't refused in the last 60 s, (2) the bot is in it,
 * (3) a live member lookup ({@link DiscordView#member}, cached 60 s), (4) Manage Server by the same rule as the Discord
 * dashboard. A refusal at (3) or (4) is a 403, and the server isn't trusted from the session list again for 60 s.
 */
public final class GuildAccess {
    public static final Duration DISTRUST_FOR = Duration.ofSeconds(60);
    static final int DISTRUST_SIZE = 5_000;
    static final String NEED_MANAGE = "You need Manage Server in this server.";

    public sealed interface Result permits Allowed, Denied {}
    public record Allowed(DiscordView.GuildInfo guild) implements Result {}
    public record Denied(ApiResponse response) implements Result {}

    private final DiscordView discord;
    private final Cache<String, Instant> distrusted;

    public GuildAccess(DiscordView discord, Clock clock) {
        this.discord = discord;
        this.distrusted = Caffeine.newBuilder().maximumSize(DISTRUST_SIZE).expireAfterWrite(DISTRUST_FOR.toNanos(), TimeUnit.NANOSECONDS)
                .ticker(() -> { Instant n = clock.instant(); return n.getEpochSecond() * 1_000_000_000L + n.getNano(); })
                .executor(Runnable::run).build();
    }

    public Result check(WebSessions.Session session, String guildId) {
        String key = session.hash() + '|' + guildId;
        boolean listed = session.guilds().stream().anyMatch(g -> g.id().equals(guildId));
        if (!listed || distrusted.getIfPresent(key) != null) return new Denied(ApiErrors.forbidden(NEED_MANAGE));
        var guild = discord.guild(guildId);
        if (guild.isEmpty()) return new Denied(ApiErrors.of(404, "not_found", "BunnyNexus isn't in this server yet. Add it first."));
        return switch (discord.member(guildId, session.userId())) {
            case MANAGER -> new Allowed(guild.get());
            case NOT_MANAGER, NOT_MEMBER -> {
                distrusted.put(key, Instant.EPOCH);
                yield new Denied(ApiErrors.forbidden(NEED_MANAGE));
            }
            case BUSY -> new Denied(ApiErrors.busy("Discord is busy. Try again in a few seconds."));
            case UNAVAILABLE -> new Denied(ApiErrors.discordUnavailable("Discord didn't answer. Try again in a few seconds.", ApiErrors.BUSY_RETRY_SECONDS));
        };
    }
}
