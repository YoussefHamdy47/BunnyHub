package org.bunnys;

import net.dv8tion.jda.api.requests.GatewayIntent;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyHubBuilder;
import org.bunnys.handler.utils.TokenLoader;

/**
 * Entry point: picks the database (refusing the production one for a test instance) and starts BunnyNexus on the
 * BunnyHub framework.
 */
public class Main {
    public static void main(String[] args) {
        // MONGO_DB_NAME overrides the database (default GBF); a test instance refuses to run on GBF.
        String database = Deployment.databaseName(TokenLoader::getEnvQuietly);
        Deployment.requireSafe(Deployment.testInstance(), database);
        Deployment.requireTestToken(Deployment.testInstance(), TokenLoader.getEnvQuietly("TOKEN"));
        builder(database).build();
    }

    /**
     * The bot's settings. Slash commands are rare, so 4 command and 2 autocomplete workers are enough; the queues
     * bound bursts, idle workers exit after a minute, and the Mongo pool follows these numbers (14 connections).
     */
    static BunnyHubBuilder builder(String database) {
        // Commands, events, buttons, modals, selects and services are discovered under org.bunnys.<kind>.
        return BunnyHub.create()
                .setBasePackage("org.bunnys")
                .setDatabaseName(database)
                .setTokenKey("TOKEN")
                .setCommandPool(4, 100)
                .setAutocompletePool(2, 32)
                .addIntents(GatewayIntent.GUILD_MESSAGES, GatewayIntent.DIRECT_MESSAGES)
                .addDeveloperIds("333644367539470337")
                .addTestServerIds(Deployment.testServers(TokenLoader.getEnvQuietly("TEST_SERVERS")))
                // A test instance shares servers with other people: its commands exist only in its own test server.
                .setCommandGuildOnly(Deployment.testInstance() ? Deployment.TEST_COMMAND_SERVER : null)
                .setLogActions(false);
    }
}
