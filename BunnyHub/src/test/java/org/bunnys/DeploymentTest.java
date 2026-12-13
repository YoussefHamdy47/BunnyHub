package org.bunnys;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The database override keeps production on GBF by default, and a test instance can never run on it. */
class DeploymentTest {
    static String name(String value) {
        Map<String, String> env = new HashMap<>();
        if (value != null) env.put(Deployment.DATABASE_KEY, value);
        return Deployment.databaseName(env::get);
    }

    @Test void withoutAnOverrideTheDatabaseStaysGbf() {
        assertEquals("GBF", Deployment.PRODUCTION_DATABASE);
        assertEquals("GBF", name(null));
        assertEquals("GBF", name(""));
        assertEquals("GBF", name("   "));
    }

    @Test void anOverrideIsUsedAsGiven() {
        assertEquals("GBF_test", name("GBF_test"));
        assertEquals("bunny-live-test", name("  bunny-live-test "));
    }

    @Test void invalidNamesAreRefusedRatherThanGuessed() {
        for (String bad : new String[]{"a.b", "a/b", "a b", "$db", "x".repeat(64)})
            assertThrows(IllegalArgumentException.class, () -> name(bad), bad);
    }

    @Test void aTestInstanceRefusesTheProductionDatabase() {
        assertThrows(IllegalStateException.class, () -> Deployment.requireSafe(true, "GBF"));
        assertThrows(IllegalStateException.class, () -> Deployment.requireSafe(true, "gbf"), "case-insensitive, as on Windows");
        assertDoesNotThrow(() -> Deployment.requireSafe(true, "GBF_test"));
        assertDoesNotThrow(() -> Deployment.requireSafe(false, "GBF"), "production itself is unchanged");
    }

    /** A made-up token in Discord's shape: base64 of the bot id, then two segments that are never read. */
    static String token(String botId) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(botId.getBytes()) + ".GxYzAb.not-a-real-secret-0123456789abcdef";
    }

    @Test void theBotIdIsReadFromTheTokensFirstSegmentOnly() {
        assertEquals(java.util.Optional.of("795361755223556116"), Deployment.tokenBotId(token("795361755223556116")));
        assertEquals(java.util.Optional.of("1234567890123456789"), Deployment.tokenBotId(" " + token("1234567890123456789") + " "));
        assertTrue(Deployment.tokenBotId("not a token").isEmpty());
        assertTrue(Deployment.tokenBotId("").isEmpty());
        assertTrue(Deployment.tokenBotId(null).isEmpty());
    }

    @Test void aTestInstanceRefusesTheProductionApplicationsToken() {
        var failure = assertThrows(IllegalStateException.class, () -> Deployment.requireTestToken(true, token(Deployment.PRODUCTION_APPLICATION_ID)));
        assertTrue(failure.getMessage().contains("production"));
        assertThrows(IllegalStateException.class, () -> Deployment.requireTestToken(true, "garbage"), "unreadable: refused, not guessed");
        assertThrows(IllegalStateException.class, () -> Deployment.requireTestToken(true, null));
        assertDoesNotThrow(() -> Deployment.requireTestToken(false, token(Deployment.PRODUCTION_APPLICATION_ID)), "production itself is unchanged");
    }

    @Test void aTestInstanceRefusesAnyBotButTheTestBot() {
        var failure = assertThrows(IllegalStateException.class, () -> Deployment.requireTestToken(true, token("1043515676960247999")));
        assertTrue(failure.getMessage().contains("not the test bot 818157530336591882"), failure.getMessage());
    }

    @Test void aTestInstanceRunsAsTheTestBot() {
        assertEquals("818157530336591882", Deployment.TEST_APPLICATION_ID);
        assertDoesNotThrow(() -> Deployment.requireTestToken(true, token("818157530336591882")));
    }

    @Test void theTestLauncherChecksTheTokenWithoutAnyProductionFile() throws Exception {
        // The launcher is a local test script, not shipped to main; checked wherever it is present.
        var launcher = java.nio.file.Path.of("start_test_server.bat");
        assumeTrue(java.nio.file.Files.exists(launcher), "start_test_server.bat is not in this checkout");
        String bat = java.nio.file.Files.readString(launcher);
        assertTrue(bat.contains(Deployment.PRODUCTION_APPLICATION_ID), "the launcher compares with the same public id");
        assertTrue(bat.contains("set \"TEST_APP_ID=" + Deployment.TEST_APPLICATION_ID + "\""), "the launcher requires the same test bot");
        assertFalse(bat.contains("\".env\""), "the launcher never opens the production .env");
    }

    @Test void aTestInstanceIsOnlyThatWhenAskedFor() {
        assertFalse(Deployment.testInstance(), "the normal start script sets no test flag");
    }

    @Test void testServersAreOnlyTheIdsGiven() {
        assertArrayEquals(new String[]{"123456789012345678", "123456789012345679"}, Deployment.testServers(" 123456789012345678, 123456789012345679,123456789012345678 "));
        assertEquals(0, Deployment.testServers("").length, "set to nothing: no test server at all");
        assertEquals(0, Deployment.testServers("abc, 12").length);
    }

    @Test void aTestInstanceRegistersCommandsOnlyInBunnyTimersProductionStaysGlobal() {
        assertNull(Main.builder("GBF").snapshot().getCommandGuildId(), "production: global commands");
        String before = System.getProperty(Deployment.TEST_INSTANCE);
        System.setProperty(Deployment.TEST_INSTANCE, "true");
        try {
            assertEquals("1043515676960247828", Main.builder("GBF_test").snapshot().getCommandGuildId());
        } finally {
            if (before == null) System.clearProperty(Deployment.TEST_INSTANCE); else System.setProperty(Deployment.TEST_INSTANCE, before);
        }
    }
}
