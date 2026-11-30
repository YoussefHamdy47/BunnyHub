package org.bunnys.bunnynexus.botapi;

import net.dv8tion.jda.api.JDA;
import org.bunnys.handler.BunnyHub;

/**
 * The Bot API's only door to JDA (docs/WEBSITE_DESIGN.md section 7.3): read-only answers, never the {@code JDA}
 * object. Phase 1 needs only these two; guilds, members, channels and roles arrive with the dashboard (phase 3).
 */
public interface DiscordView {
    /** JDA is connected to Discord. */
    boolean connected();

    /** Servers the bot is in, from JDA's cache. */
    int serverCount();

    /** Over the running bot. */
    static DiscordView of(BunnyHub client) {
        return new DiscordView() {
            @Override public boolean connected() {
                JDA jda = client.getJDA();
                return jda != null && jda.getStatus() == JDA.Status.CONNECTED;
            }

            @Override public int serverCount() {
                JDA jda = client.getJDA();
                return jda == null ? 0 : (int) jda.getGuildCache().size();
            }
        };
    }
}
