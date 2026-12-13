package org.bunnys.handler.utils;

import io.github.cdimascio.dotenv.Dotenv;
import io.github.cdimascio.dotenv.DotenvException;
import org.bunnys.utils.BunnyLog;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads settings from the environment or a {@code .env} file, never from the packaged jar. */
public class TokenLoader {
    /** {@code -Dbunny.env.file=.env.test} reads that file (in the working directory) instead of {@code .env}. */
    public static final String ENV_FILE_PROPERTY = "bunny.env.file";
    private static Dotenv dotenv;

    /**
     * The explicitly requested env file, if any. A requested file that does not exist is an error: silently
     * falling back to {@code .env} would start a test instance with production settings.
     */
    static String requestedFile(String requested, java.util.function.Predicate<String> exists) {
        if (requested == null || requested.isBlank()) return null;
        String name = requested.strip();
        if (name.contains("/") || name.contains("\\") || !name.startsWith(".env"))
            throw new IllegalStateException(ENV_FILE_PROPERTY + " must name an .env* file in the working directory.");
        if (!exists.test(name)) throw new IllegalStateException("Env file " + name + " not found; refusing to fall back to .env.");
        return name;
    }

    /** An old place for settings that is no longer read: a file left there only gets a warning. */
    static final Path OLD_RESOURCES_FILE = Path.of("src", "main", "resources", ".env");

    private static synchronized void init() {
        if (dotenv == null) {
            dotenv = load(Path.of("."), System.getProperty(ENV_FILE_PROPERTY));
            if (Files.exists(OLD_RESOURCES_FILE))
                BunnyLog.warning("src/main/resources/.env is no longer read. Settings come only from .env in the working directory"
                        + " or from environment variables; delete that file.");
        }
    }

    /**
     * Settings from {@code directory}: the requested {@code .env*} file, else {@code .env}, plus the environment. Only
     * that directory is read; nothing under {@code src/main/resources} ever is.
     */
    static Dotenv load(Path directory, String requestedProperty) {
        String requested = requestedFile(requestedProperty, name -> Files.exists(directory.resolve(name)));
        if (requested != null) {
            var loaded = Dotenv.configure().directory(directory.toString()).filename(requested).load();
            BunnyLog.info("Settings loaded from " + requested + " (not .env).");
            return loaded;
        }
        try {
            return Dotenv.configure().directory(directory.toString()).ignoreIfMissing().load();
        } catch (DotenvException e) {
            BunnyLog.warning("No .env file found. Searching system environment variables...");
            return Dotenv.configure().ignoreIfMissing().load();
        }
    }

    public static String getEnv(String key) {
        init();
        String value = dotenv.get(key);

        if (value == null || value.trim().isEmpty()) {
            BunnyLog.warning("Environment variable '" + key + "' not found.");
            return null;
        }
        return value;
    }

    /** Optional keys: returns null without logging a warning. */
    public static String getEnvQuietly(String key) {
        init();
        String value = dotenv.get(key);
        return value == null || value.trim().isEmpty() ? null : value;
    }

    public static String getToken(String tokenKey) {
        init();

        String keyToSearch = (tokenKey != null && !tokenKey.isEmpty()) ? tokenKey : "DISCORD_TOKEN";

        String token = dotenv.get(keyToSearch);

        if (token == null || token.trim().isEmpty()) {
            BunnyLog.error("Failed to load token. Key '" + keyToSearch + "' not found.");
            throw new IllegalArgumentException("Missing Discord Token");
        }

        BunnyLog.info("Discord token retrieved successfully using key: " + keyToSearch);
        return token;
    }
}
