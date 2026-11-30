package org.bunnys.bunnynexus.details;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** The real Steam captures of 2026-11-30, parsed: for details tests and the API's contract fixtures. */
public final class DetailsFixtures {
    private DetailsFixtures() {}

    public static final Instant FETCHED = Instant.parse("2026-11-30T12:00:00Z");

    static byte[] resource(String path) {
        try (InputStream in = DetailsFixtures.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException(path + " is missing");
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] items() { return resource("/steam/getitems-details-2026-11-30.json"); }

    static Map<Integer, String> tags() { return SteamDetails.tagNames(resource("/steam/taglist-2026-11-30.json")); }

    static Map<Long, GameDetails> all() { return SteamDetails.parse(items(), tags(), Set.of(), FETCHED); }

    /** Hades (app 1145360), as stored after a real fetch. */
    public static GameDetails hades() { return all().get(1145360L); }
}
