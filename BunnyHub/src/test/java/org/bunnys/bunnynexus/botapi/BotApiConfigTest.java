package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Section 11.2. */
class BotApiConfigTest {
    static final String KEY_A = Base64.getEncoder().encodeToString(TestRequests.KEY_1);
    static final String KEY_B = Base64.getUrlEncoder().withoutPadding().encodeToString(TestRequests.KEY_2);

    private static BotApiConfig read(String... pairs) {
        Map<String, String> env = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) env.put(pairs[i], pairs[i + 1]);
        return BotApiConfig.from(env::get);
    }

    @Test void offUnlessExactlyTrue() {
        assertFalse(read().enabled());
        assertFalse(read("BOT_API_ENABLED", "yes", "BOT_API_KEYS", "nonsense").enabled(), "nothing else is even read");
        assertFalse(read("BOT_API_ENABLED", "false").enabled());
        // Exactly "true": no other spelling, no spaces around it.
        for (String almost : new String[]{"TRUE", "True", " true", "true ", "true\n", "1", "on"})
            assertFalse(read("BOT_API_ENABLED", almost, "BOT_API_KEYS", "1:" + KEY_A).enabled(), "'" + almost + "' is not exactly true");
        assertTrue(read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A).enabled());
    }

    @Test void defaults() {
        var c = read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A);
        assertEquals(8081, c.port());
        assertTrue(c.writes(), "writes are on unless the kill switch says false");
        assertFalse(c.accessLog());
        assertTrue(c.clientSecret().isEmpty());
        assertTrue(c.dashboardUrl().isEmpty());
        assertEquals("127.0.0.1", c.bindAddress().getHostAddress(), "locally: loopback only");
    }

    @Test void onRailwayItBindsEveryAddress() {
        var c = read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A, "RAILWAY_PRIVATE_DOMAIN", "bot.railway.internal");
        assertTrue(c.bindAddress().isAnyLocalAddress());
        assertTrue(c.bindAddress() instanceof java.net.Inet6Address, "::, which also takes IPv4");
    }

    @Test void keysParseWithRotation() {
        var c = read("BOT_API_ENABLED", "true", "BOT_API_KEYS", " 1:" + KEY_A + " , 2:" + KEY_B);
        assertArrayEquals(TestRequests.KEY_1, c.key(1).orElseThrow());
        assertArrayEquals(TestRequests.KEY_2, c.key(2).orElseThrow(), "base64url also works");
        assertTrue(c.key(3).isEmpty());
    }

    @Test void badKeysAreRefusedNamingTheIdOnly() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[31]);
        for (String bad : new String[]{"1:" + shortKey, "3:" + KEY_A, "x:" + KEY_A, KEY_A, "1:" + KEY_A + ",1:" + KEY_A, "1:***", "1:"}) {
            var error = assertThrows(IllegalStateException.class, () -> read("BOT_API_ENABLED", "true", "BOT_API_KEYS", bad), bad);
            assertFalse(error.getMessage().contains(KEY_A) || error.getMessage().contains(shortKey), "never the value");
        }
        assertThrows(IllegalStateException.class, () -> read("BOT_API_ENABLED", "true"), "missing keys");
        assertTrue(assertThrows(IllegalStateException.class, () -> read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + shortKey))
                .getMessage().contains("shorter than 32 bytes"));
    }

    @Test void portAndSwitches() {
        var c = read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A, "BOT_API_PORT", "9090", "BOT_API_WRITES", "false",
                "BOT_API_ACCESS_LOG", "true", "DASHBOARD_URL", "http://localhost:3000", "DISCORD_CLIENT_SECRET", "s3cr3t");
        assertEquals(9090, c.port());
        assertFalse(c.writes());
        assertTrue(c.accessLog());
        assertEquals("http://localhost:3000", c.dashboardUrl().orElseThrow().toString());
        assertEquals("s3cr3t", c.clientSecret().orElseThrow());
        assertThrows(IllegalStateException.class, () -> read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A, "BOT_API_PORT", "99999"));
        for (String bad : new String[]{"http://app.example.com", "https://app.example.com/", "https://x.example.com/path", "not a url"})
            assertThrows(IllegalStateException.class, () -> read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A, "DASHBOARD_URL", bad), bad);
    }

    @Test void toStringPrintsNamesOnly() {
        var c = read("BOT_API_ENABLED", "true", "BOT_API_KEYS", "1:" + KEY_A, "DISCORD_CLIENT_SECRET", "s3cr3t", "DASHBOARD_URL", "https://secret-host.example.com");
        String text = c.toString();
        assertFalse(text.contains(KEY_A) || text.contains("s3cr3t") || text.contains("secret-host"), text);
        assertTrue(text.contains("BOT_API_KEYS"));
    }
}
