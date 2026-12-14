package org.bunnys.bunnynexus.activity;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import org.bunnys.Deployment;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.cards.Card;
import org.bunnys.utils.BunnyLog;

import java.awt.Color;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** Owner-requested activity feed, confined to the support server and the production application. */
public final class BotActivity {
    public static final String GUILD_ID = "704781378113241159", CHANNEL_ID = "794670846970167326";
    public static final ZoneId ZONE = ZoneId.of("Africa/Cairo");

    private BotActivity() {}

    public static boolean enabled(JDA jda) {
        return !Deployment.testInstance() && jda != null
                && Deployment.PRODUCTION_APPLICATION_ID.equals(jda.getSelfUser().getId());
    }

    public static boolean ready(JDA jda) {
        if (jda == null) return false;
        var shards = jda.getShardManager();
        return shards == null ? jda.getStatus() == JDA.Status.CONNECTED
                : shards.getShardsQueued() == 0 && !shards.getShards().isEmpty()
                && shards.getShards().stream().allMatch(s -> s.getStatus() == JDA.Status.CONNECTED);
    }

    /** Resolve through the server, so a bad channel id can never redirect a notice elsewhere. */
    public static TextChannel channel(JDA jda) {
        if (!enabled(jda)) return null;
        var shards = jda.getShardManager();
        var guild = shards == null ? jda.getGuildById(GUILD_ID) : shards.getGuildById(GUILD_ID);
        if (guild == null) return null;
        var channel = guild.getTextChannelById(CHANNEL_ID);
        return channel != null && channel.canTalk() ? channel : null;
    }

    public record Totals(int servers, long members) {}

    public static Totals totals(JDA jda) { return totals(jda, null, false); }

    /** Normalize the changed server explicitly, independent of when JDA updates its guild cache. */
    public static Totals totals(JDA jda, Guild changed, boolean joined) {
        var guilds = new LinkedHashMap<String, Guild>();
        var shards = jda.getShardManager();
        for (Guild guild : shards == null ? jda.getGuilds() : shards.getGuilds()) guilds.put(guild.getId(), guild);
        if (changed != null) {
            if (joined) guilds.put(changed.getId(), changed);
            else guilds.remove(changed.getId());
        }
        return new Totals(guilds.size(), guilds.values().stream().mapToLong(g -> Math.max(0, g.getMemberCount())).sum());
    }

    public static Card membership(Guild guild, boolean joined, Totals totals, Instant now) {
        return Card.builder().title(joined ? "BunnyNexus joined a server" : "BunnyNexus left a server")
                .accent(joined ? new Color(0x57F287) : new Color(0xED4245))
                .field("Server", MarkdownSanitizer.escape(guild.getName().replace('\n', ' ').replace('\r', ' ')))
                .field("Server ID", guild.getId())
                .field("Members in this server", guild.getMemberCount() < 0 ? "Unknown" : number(guild.getMemberCount()))
                .field("Total servers", number(totals.servers()))
                .field("Members across servers", number(totals.members()))
                .footer("<t:" + now.getEpochSecond() + ":f> | Member counts include bots and overlapping memberships.")
                .build();
    }

    public static Card daily(Totals totals, Instant now, long startedAt, long ping, int commands, String version) {
        var uptime = Duration.between(Instant.ofEpochMilli(startedAt), now);
        if (uptime.isNegative()) uptime = Duration.ZERO;
        return Card.builder().title("BunnyNexus daily stats")
                .field("Servers", number(totals.servers()))
                .field("Members across servers", number(totals.members()))
                .field("Uptime", uptime.toDays() + "d " + uptime.toHoursPart() + "h " + uptime.toMinutesPart() + "m")
                .field("Gateway latency", ping < 0 ? "Unavailable" : number(ping) + " ms")
                .field("Commands", number(commands))
                .field("Version", version)
                .footer(now.atZone(ZONE).toLocalDate() + " | Daily at 12:00 Cairo time. Members include bots and overlapping memberships.")
                .build();
    }

    /** Queue only: no database or blocking network work on the gateway thread. */
    public static void notifyMembership(BunnyHub client, Guild guild, boolean joined, Instant now) {
        var jda = client.getJDA();
        if (!enabled(jda)) return;
        try {
            var channel = channel(jda);
            if (channel == null) { BunnyLog.warning("[BotActivity] Support activity channel unavailable; notice not sent."); return; }
            channel.sendMessage(membership(guild, joined, totals(jda, guild, joined), now).message())
                    .setAllowedMentions(List.of()).queue(ignored -> {},
                            failure -> BunnyLog.warning("[BotActivity] Server notice not sent: " + failure.getClass().getSimpleName()));
        } catch (RuntimeException failure) {
            BunnyLog.warning("[BotActivity] Server notice not sent: " + failure.getClass().getSimpleName());
        }
    }

    private static String number(long n) { return String.format(Locale.US, "%,d", n); }
}
