package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** Section 5.1: every JDK server property we set must exist in the running JDK, or it silently does nothing. */
class ApiServerLimitsTest {
    @Test void everyJdkLimitIsReadByThisJdk() throws IOException {
        var module = ModuleLayer.boot().findModule("jdk.httpserver").orElseThrow();
        String classFile;
        try (InputStream in = module.getResourceAsStream("sun/net/httpserver/ServerConfig$1.class")) {
            assertNotNull(in, "the JDK's ServerConfig moved; re-check section 5.1");
            classFile = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        for (String name : ApiServer.JDK_LIMITS.keySet()) assertTrue(classFile.contains(name), name + " is not read by this JDK");
        assertEquals(7, ApiServer.JDK_LIMITS.size());
        assertEquals("16384", ApiServer.JDK_LIMITS.get("sun.net.httpserver.maxReqHeaderSize"), "16 KB of headers");
        assertEquals("64", ApiServer.JDK_LIMITS.get("sun.net.httpserver.maxReqHeaders"), "section 5.1: at most 64 headers");
    }
}
