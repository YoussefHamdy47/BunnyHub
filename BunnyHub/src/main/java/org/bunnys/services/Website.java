package org.bunnys.services;

import org.bunnys.bunnynexus.freebies.FreebieInvite;
import org.bunnys.bunnynexus.web.WebConfig;
import org.bunnys.bunnynexus.web.WebSite;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;
import org.bunnys.handler.utils.TokenLoader;
import org.bunnys.utils.BunnyLog;

/**
 * The public website and its read-only API (docs/WEBSITE_DESIGN.md). Nothing starts unless {@code WEB_ENABLED=true};
 * a bad setting or a taken port is logged and the bot runs on without the site.
 */
@SuppressWarnings("unused") // Discovered reflectively by BunnyServices.
public final class Website implements BunnyService {
    private WebSite site;

    @Override public String name() { return "website"; }

    @Override public synchronized void start(BunnyHub client) {
        WebConfig config;
        try {
            config = WebConfig.from(TokenLoader::getEnvQuietly);
        } catch (IllegalStateException refused) {
            BunnyLog.warning("[Web] Not started: " + refused.getMessage());
            return;
        }
        if (!config.enabled()) return;
        try {
            site = WebSite.start(config, client);
            // Free-game posts link to the site (https only, so a local http test run adds nothing).
            FreebieInvite.website(config.link("/free-games?ref=discord"));
        } catch (Exception refused) {
            BunnyLog.warning("[Web] Not started: " + refused.getClass().getSimpleName()
                    + (refused.getMessage() == null ? "" : " (" + refused.getMessage() + ")"));
        }
    }

    @Override public synchronized void shutdown() {
        FreebieInvite.website(null);
        if (site != null) site.stop();
        site = null;
    }
}
