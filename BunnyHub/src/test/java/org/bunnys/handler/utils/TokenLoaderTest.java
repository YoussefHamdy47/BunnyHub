package org.bunnys.handler.utils;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

/** A requested env file is used as-is or the start fails; it never silently falls back to the production .env. */
class TokenLoaderTest {
    final Set<String> present = Set.of(".env", ".env.test");

    @Test void noRequestMeansTheUsualEnvFile() {
        assertNull(TokenLoader.requestedFile(null, present::contains));
        assertNull(TokenLoader.requestedFile(" ", present::contains));
    }

    @Test void aRequestedFileIsUsed() {
        assertEquals(".env.test", TokenLoader.requestedFile(" .env.test ", present::contains));
    }

    @Test void aMissingRequestedFileFailsInsteadOfFallingBack() {
        var failure = assertThrows(IllegalStateException.class, () -> TokenLoader.requestedFile(".env.staging", present::contains));
        assertTrue(failure.getMessage().contains("refusing to fall back"));
    }

    @Test void aSettingsFileUnderResourcesIsNeverRead(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var resources = java.nio.file.Files.createDirectories(dir.resolve("src/main/resources"));
        java.nio.file.Files.writeString(resources.resolve(".env"), "BUNNY_ONLY_IN_RESOURCES=yes\n");
        assertNull(TokenLoader.load(dir, null).get("BUNNY_ONLY_IN_RESOURCES"), "no .env in the working directory: resources are not a fallback");
        java.nio.file.Files.writeString(dir.resolve(".env"), "BUNNY_IN_ROOT=yes\n");
        var withRoot = TokenLoader.load(dir, null);
        assertEquals("yes", withRoot.get("BUNNY_IN_ROOT"));
        assertNull(withRoot.get("BUNNY_ONLY_IN_RESOURCES"));
        assertEquals(java.nio.file.Path.of("src", "main", "resources", ".env"), TokenLoader.OLD_RESOURCES_FILE, "the file the startup warning looks for");
    }

    @Test void onlyEnvFilesInTheWorkingDirectory() {
        for (String bad : new String[]{"../.env.test", "C:\\x\\.env.test", "config.txt", "sub/.env.test"})
            assertThrows(IllegalStateException.class, () -> TokenLoader.requestedFile(bad, n -> true), bad);
    }
}
