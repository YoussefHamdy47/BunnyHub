package org.bunnys;

import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Which database this process uses, and the guard that keeps a test instance away from production.
 *
 * <p>{@code MONGO_DB_NAME} (optional, from .env) overrides the database name; without it the bot uses
 * {@value #PRODUCTION_DATABASE} exactly as before. A test instance ({@code -Dbunny.test.instance=true}, set by
 * {@code start_test_server.bat}) refuses to start on the production database.
 */
public final class Deployment {
    private Deployment() {}

    public static final String PRODUCTION_DATABASE = "GBF", DATABASE_KEY = "MONGO_DB_NAME", TEST_INSTANCE = "bunny.test.instance";
    /** MongoDB database name rules: no {@code / \ . " $ *  < > : | ?}, spaces or NUL, at most 63 bytes. */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1,63}");

    /** The configured database name, or {@value #PRODUCTION_DATABASE} when the key is missing or blank. */
    public static String databaseName(Function<String, String> env) {
        String raw = env.apply(DATABASE_KEY);
        if (raw == null || raw.isBlank()) return PRODUCTION_DATABASE;
        String name = raw.strip();
        if (!VALID.matcher(name).matches())
            throw new IllegalArgumentException(DATABASE_KEY + " must be 1-63 letters, digits, '_' or '-'.");
        return name;
    }

    /** A test instance must never use the production database (compared case-insensitively, as on Windows). */
    public static void requireSafe(boolean testInstance, String databaseName) {
        if (testInstance && PRODUCTION_DATABASE.equalsIgnoreCase(databaseName))
            throw new IllegalStateException("Test instance refused: " + DATABASE_KEY + " must not be " + PRODUCTION_DATABASE
                    + ". Set a separate test database name in the test env file.");
    }

    /** The bot's own test server, used while {@code TEST_SERVERS} isn't set. */
    static final String TEST_SERVER = "1187559385359200316";

    /** The test servers ({@code TEST_SERVERS}, ids separated by commas). A value with no valid id means none at all. */
    public static String[] testServers(String raw) {
        if (raw == null) return new String[]{TEST_SERVER};
        return java.util.Arrays.stream(raw.split("[,\\s]+")).filter(id -> id.matches("[0-9]{17,20}")).distinct().toArray(String[]::new);
    }

    /** The only server a test instance registers slash commands in (BunnyTimers). Production stays global. */
    public static final String TEST_COMMAND_SERVER = "1043515676960247828";

    public static boolean testInstance() { return Boolean.getBoolean(TEST_INSTANCE); }

    /** The production BunnyNexus application's id (public: it is in the invite link), which is also its bot user id. */
    public static final String PRODUCTION_APPLICATION_ID = "795361755223556116";

    /** The one test application (BunnyNexus test bot) a test instance may run as. Any other bot is refused. */
    public static final String TEST_APPLICATION_ID = "818157530336591882";

    /**
     * The bot user id a Discord token belongs to: its first segment is that id in base64. Empty when the token doesn't
     * have that shape. Only the id is decoded; the rest of the token is never looked at.
     */
    public static java.util.Optional<String> tokenBotId(String token) {
        if (token == null) return java.util.Optional.empty();
        String first = token.strip().split("\\.", 2)[0];
        try {
            String id = new String(java.util.Base64.getUrlDecoder().decode(first.replace('+', '-').replace('/', '_').replace("=", "")),
                    java.nio.charset.StandardCharsets.US_ASCII);
            return id.matches("[0-9]{17,20}") ? java.util.Optional.of(id) : java.util.Optional.empty();
        } catch (IllegalArgumentException notBase64) {
            return java.util.Optional.empty();
        }
    }

    /**
     * A test instance must run as a separate test application. Checked from the test token alone, so no production
     * secret is needed on the machine: a token whose bot is the production application, or that can't be read, is refused.
     */
    public static void requireTestToken(boolean testInstance, String token) {
        if (!testInstance) return;
        var id = tokenBotId(token);
        if (id.isEmpty())
            throw new IllegalStateException("Test instance refused: TOKEN in the test env file isn't a Discord bot token.");
        if (id.get().equals(PRODUCTION_APPLICATION_ID))
            throw new IllegalStateException("Test instance refused: TOKEN belongs to the production BunnyNexus application. Use the separate test application's token.");
        if (!id.get().equals(TEST_APPLICATION_ID))
            throw new IllegalStateException("Test instance refused: TOKEN belongs to bot " + id.get() + ", not the test bot " + TEST_APPLICATION_ID
                    + ". Only the test bot may run as a test instance.");
    }
}
