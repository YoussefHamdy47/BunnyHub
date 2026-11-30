package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** Section 4.1: every JDK server property we set must exist in the running JDK, or it silently does nothing. */
class WebServerLimitsTest {
    @Test void everyJdkLimitIsReadByThisJdk() throws IOException {
        var module = ModuleLayer.boot().findModule("jdk.httpserver").orElseThrow();
        String classFile;
        try (InputStream in = module.getResourceAsStream("sun/net/httpserver/ServerConfig$1.class")) {
            assertNotNull(in, "the JDK's ServerConfig moved; re-check section 4.1");
            classFile = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        for (String name : WebServer.JDK_LIMITS.keySet()) assertTrue(classFile.contains(name), name + " is not read by this JDK");
        assertEquals(6, WebServer.JDK_LIMITS.size());
    }
}
