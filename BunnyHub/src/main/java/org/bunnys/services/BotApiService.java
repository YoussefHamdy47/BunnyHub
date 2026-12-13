package org.bunnys.services;

import org.bunnys.bunnynexus.botapi.BotApi;
import org.bunnys.bunnynexus.botapi.BotApiConfig;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;
import org.bunnys.handler.utils.TokenLoader;
import org.bunnys.utils.BunnyLog;

/**
 * The private Bot API the website calls (docs/WEBSITE_DESIGN.md section 5). Nothing starts unless
 * {@code BOT_API_ENABLED=true}; a bad setting or a taken port is logged and the bot runs on without it.
 */
@SuppressWarnings("unused") // Discovered reflectively by BunnyServices.
public final class BotApiService implements BunnyService {
    private BotApi api;

    @Override public String name() { return "bot-api"; }

    /** Running website changes are drained before the systems they use stop (audit finding 3). */
    @Override public boolean stopsFirst() { return true; }

    @Override public synchronized void start(BunnyHub client) {
        BotApiConfig config;
        try {
            config = BotApiConfig.from(TokenLoader::getEnvQuietly);
        } catch (IllegalStateException refused) {
            BunnyLog.warning("[BotApi] Not started: " + refused.getMessage());
            return;
        }
        if (!config.enabled()) return;
        try {
            api = BotApi.start(config, client);
        } catch (Exception refused) {
            BunnyLog.warning("[BotApi] Not started: " + refused.getClass().getSimpleName()
                    + (refused.getMessage() == null ? "" : " (" + refused.getMessage() + ")"));
        }
    }

    @Override public synchronized void shutdown() {
        if (api != null) api.stop();
        api = null;
    }
}
