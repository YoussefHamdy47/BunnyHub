package org.bunnys.bunnynexus.details;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** Section 6.6: media only from allowlisted https hosts; contract/media-hosts.json is the same list for the website. */
class MediaHostsTest {
    static final Path FILE = Path.of("contract", "media-hosts.json");
    static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    @Test void onlyHttpsOnTheList() {
        assertTrue(MediaHosts.allowed("https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1/ss.jpg").isPresent());
        assertTrue(MediaHosts.allowed("https://cdn1.epicgames.com/offer/x.jpg").isPresent());
        for (String bad : List.of("http://shared.akamai.steamstatic.com/x.jpg", "https://evil.example.com/x.jpg",
                "https://shared.akamai.steamstatic.com.evil.example.com/x.jpg", "https://user@cdn1.epicgames.com/x.jpg",
                "https://cdn1.epicgames.com:8443/x.jpg", "javascript:alert(1)", "data:image/png;base64,AAAA", "//cdn1.epicgames.com/x.jpg",
                "https://cdn1.epicgames.com/x.jpg\"onerror=alert(1)", "https://cdn1.epicgames.com/x y.jpg", "https://CDN1.epicgames.com/é.jpg"))
            assertTrue(MediaHosts.allowed(bad).isEmpty(), bad);
        assertTrue(MediaHosts.allowed("https://CDN1.EpicGames.com/x.jpg").isPresent(), "host names ignore case");
    }

    @Test void theContractFileIsTheSameList() throws IOException {
        ObjectNode expected = JSON.createObjectNode();
        expected.put("description", "Section 6.6 media host allowlist: the bot keeps media only from these https hosts; the website's images.remotePatterns is built from this list.");
        var hosts = expected.putArray("hosts");
        new TreeSet<>(MediaHosts.HOSTS).forEach(hosts::add);
        if (Boolean.getBoolean("bunny.contract.write")) Files.writeString(FILE, JSON.writeValueAsString(expected) + "\n", StandardCharsets.UTF_8);
        assertTrue(Files.exists(FILE), FILE + " is missing; run with -Dbunny.contract.write=true");
        assertEquals(JSON.readTree(Files.readString(FILE, StandardCharsets.UTF_8)), JSON.readTree(JSON.writeValueAsString(expected)));
    }
}
