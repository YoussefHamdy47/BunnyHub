package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WebConfigTest {
    private static WebConfig read(Map<String, String> env) { return WebConfig.from(env::get); }

    @Test void offUnlessExactlyTrue() {
        assertFalse(read(Map.of()).enabled());
        assertFalse(read(Map.of("WEB_ENABLED", "yes", "PUBLIC_URL", "nonsense")).enabled(), "nothing else is even read");
        assertFalse(read(Map.of("WEB_ENABLED", "false")).enabled());
        assertTrue(read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "https://bunnynexus.example.com")).enabled());
    }

    @Test void publicUrlMustBeAnHttpsOrigin() {
        var ok = read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "https://BunnyNexus.example.com"));
        assertEquals("https://bunnynexus.example.com", ok.publicUrl().toString());
        assertEquals(443, ok.publicPort());
        assertEquals(8080, ok.port());
        for (String bad : new String[]{"http://bunnynexus.example.com", "https://bunnynexus.example.com/", "https://x.example.com/path",
                "https://x.example.com?q=1", "https://user@x.example.com", "ftp://x.example.com", "not a url", "javascript:alert(1)"})
            assertThrows(IllegalStateException.class, () -> read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", bad)), bad);
        assertThrows(IllegalStateException.class, () -> read(Map.of("WEB_ENABLED", "true")), "missing PUBLIC_URL");
    }

    @Test void plainHttpOnlyForLocalHosts() {
        assertEquals(8080, read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "http://127.0.0.1:8080")).publicPort());
        assertEquals("http://localhost:9000", read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "http://localhost:9000")).publicUrl().toString());
    }

    @Test void portIsValidated() {
        assertEquals(9090, read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "https://a.example.com", "PORT", "9090")).port());
        assertThrows(IllegalStateException.class, () -> read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "https://a.example.com", "PORT", "99999")));
    }

    @Test void toStringPrintsNamesOnly() {
        var config = read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "https://secret-host.example.com"));
        assertFalse(config.toString().contains("secret-host"));
        var error = assertThrows(IllegalStateException.class, () -> read(Map.of("WEB_ENABLED", "true", "PUBLIC_URL", "http://leak.example.com")));
        assertFalse(error.getMessage().contains("leak"), "errors name the key, never the value");
    }
}
