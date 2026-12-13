package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The frozen API contract (docs/WEBSITE_DESIGN.md section 5, "Contract v1"): {@code contract/version.json} names the
 * version and pins every fixture by the SHA-256 of its text (line endings ignored). Adding, removing or changing a
 * fixture fails this test until {@code version.json} is updated: the version bumped and a note added to
 * {@code changes} saying what changed and why. {@code -Dbunny.contract.write=true} re-pins the current fixtures, which
 * only makes sense together with that bump and note.
 */
class ContractVersionTest {
    static final Path FILE = ContractTest.DIR.resolve("version.json");

    static String sha256(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static SortedMap<String, String> fixtures() throws IOException {
        SortedMap<String, String> out = new TreeMap<>();
        try (Stream<Path> files = Files.list(ContractTest.DIR)) {
            for (Path p : files.filter(p -> p.getFileName().toString().endsWith(".json") && !p.equals(FILE)).toList())
                out.put(p.getFileName().toString(), sha256(p));
        }
        return out;
    }

    @Test void everyFixtureIsPinnedByTheContractVersion() throws IOException {
        ObjectMapper mapper = ContractTest.MAPPER;
        SortedMap<String, String> now = fixtures();
        if (ContractTest.WRITE) {
            ObjectNode doc = Files.exists(FILE) ? (ObjectNode) mapper.readTree(Files.readString(FILE, StandardCharsets.UTF_8)) : mapper.createObjectNode();
            ObjectNode pinned = mapper.createObjectNode();
            now.forEach(pinned::put);
            doc.set("fixtures", pinned);
            Files.writeString(FILE, mapper.writeValueAsString(doc) + "\n", StandardCharsets.UTF_8);
        }
        assertTrue(Files.exists(FILE), "contract/version.json is missing");
        JsonNode doc = mapper.readTree(Files.readString(FILE, StandardCharsets.UTF_8));
        int version = doc.path("version").asInt(0);
        assertTrue(version >= 1, "version must be 1 or more");
        JsonNode changes = doc.path("changes");
        assertTrue(changes.isArray() && !changes.isEmpty(), "changes needs one note per version");
        assertEquals(version, changes.get(changes.size() - 1).path("version").asInt(), "the last note must be for the current version");
        SortedMap<String, String> pinned = new TreeMap<>();
        doc.path("fixtures").fields().forEachRemaining(e -> pinned.put(e.getKey(), e.getValue().asText()));
        assertEquals(pinned, now, "contract/ changed: bump \"version\" in contract/version.json, add a note to \"changes\", "
                + "re-pin with -Dbunny.contract.write=true, and update docs/WEBSITE_DESIGN.md");
    }
}
