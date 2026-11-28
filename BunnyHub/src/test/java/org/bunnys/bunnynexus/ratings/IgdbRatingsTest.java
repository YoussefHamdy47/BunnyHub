package org.bunnys.bunnynexus.ratings;

import okhttp3.*;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class IgdbRatingsTest {
    static final String OCTOPATH = """
            [{"id":1,"name":"Octopath Traveler II","aggregated_rating":84.6,"aggregated_rating_count":31,
              "platforms":[{"id":130,"name":"Nintendo Switch"},{"id":6,"name":"PC (Microsoft Windows)"}],
              "involved_companies":[{"company":{"name":"Square Enix"},"publisher":true,"developer":false},
                                    {"company":{"name":"Acquire"},"publisher":false,"developer":true}]},
             {"id":2,"name":"Octopath Traveler","aggregated_rating":85.2,"aggregated_rating_count":60,
              "platforms":[{"id":130,"name":"Nintendo Switch"}],
              "involved_companies":[{"company":{"name":"Nintendo"},"publisher":true,"developer":false}]},
             {"id":3,"name":"Octopath Traveler","platforms":[{"id":34,"name":"Android"}]}]""";

    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test void theExactSwitchTitleIsPickedWithItsCriticScore() {
        assertEquals(new IgdbRatings.Found(85, 60), IgdbRatings.pick(bytes(OCTOPATH), "OCTOPATH TRAVELER™", Optional.empty()));
        assertEquals(new IgdbRatings.Found(85, 60), IgdbRatings.pick(bytes(OCTOPATH), "Octopath Traveler", Optional.of("Nintendo Co., Ltd.")));
        assertEquals(new IgdbRatings.Found(85, 31), IgdbRatings.pick(bytes(OCTOPATH), "Octopath Traveler II", Optional.of("SQUARE ENIX")));
    }

    @Test void anythingUncertainIsNoMatch() {
        assertInstanceOf(IgdbRatings.NoMatch.class, IgdbRatings.pick(bytes(OCTOPATH), "Octopath", Optional.empty()), "not the exact title");
        assertInstanceOf(IgdbRatings.NoMatch.class, IgdbRatings.pick(bytes(OCTOPATH), "Octopath Traveler", Optional.of("Ubisoft")), "other publisher");
        String twins = "[{\"name\":\"Tetris\",\"aggregated_rating\":80,\"aggregated_rating_count\":9,\"platforms\":[{\"name\":\"Nintendo Switch\"}]},"
                + "{\"name\":\"Tetris\",\"aggregated_rating\":70,\"aggregated_rating_count\":9,\"platforms\":[{\"name\":\"Nintendo Switch 2\"}]}]";
        assertInstanceOf(IgdbRatings.NoMatch.class, IgdbRatings.pick(bytes(twins), "Tetris", Optional.empty()), "two Switch games share it");
        String pc = "[{\"name\":\"Hades\",\"aggregated_rating\":93,\"aggregated_rating_count\":80,\"platforms\":[{\"name\":\"PC (Microsoft Windows)\"}]}]";
        assertInstanceOf(IgdbRatings.NoMatch.class, IgdbRatings.pick(bytes(pc), "Hades", Optional.empty()), "not on Switch");
        String unrated = "[{\"name\":\"Tiny Game\",\"platforms\":[{\"name\":\"Nintendo Switch\"}]}]";
        assertInstanceOf(IgdbRatings.NoMatch.class, IgdbRatings.pick(bytes(unrated), "Tiny Game", Optional.empty()), "no critics");
        for (String broken : new String[]{"", "{}", "not json", "[1,2]"})
            assertInstanceOf(IgdbRatings.NoMatch.class, IgdbRatings.pick(bytes(broken), "Tiny Game", Optional.empty()), broken);
    }

    @Test void theSearchTermCannotBreakOutOfTheQuery() {
        assertEquals("Bad Game ; fields secret;", IgdbRatings.searchTerm("Bad \"Game\\\"; fields secret;"));
        assertEquals("search \"Bad Game ; fields secret;\"; fields name,", IgdbRatings.query(IgdbRatings.searchTerm("Bad \"Game\\\"; fields secret;")).substring(0, 48));
        assertEquals(100, IgdbRatings.searchTerm("x".repeat(300)).length());
        assertEquals("", IgdbRatings.searchTerm(null));
    }

    /** Fakes Twitch and IGDB: counts token requests, answers 401 to the first search when told to. */
    static final class FakeIgdb {
        final List<String> calls = new ArrayList<>();
        boolean rejectOnce;
        OkHttpClient client() {
            return new OkHttpClient.Builder().addInterceptor(chain -> {
                var request = chain.request();
                String host = request.url().host();
                calls.add(host + " " + request.header("Authorization"));
                var response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("x");
                if (host.equals("id.twitch.tv"))
                    return response.code(200).body(ResponseBody.create("{\"access_token\":\"t" + calls.size() + "\",\"expires_in\":5000000,\"token_type\":\"bearer\"}",
                            MediaType.get("application/json"))).build();
                if (rejectOnce) { rejectOnce = false; return response.code(401).body(ResponseBody.create("", null)).build(); }
                return response.code(200).body(ResponseBody.create(OCTOPATH, MediaType.get("application/json"))).build();
            }).build();
        }
    }

    @Test void theTokenIsFetchedOnceAndAgainWhenIgdbRefusesIt() {
        var igdb = new FakeIgdb();
        try (var ratings = new IgdbRatings("id", "secret", "test", Clock.fixed(Instant.parse("2026-11-28T00:00:00Z"), ZoneOffset.UTC), igdb.client())) {
            assertEquals(new IgdbRatings.Found(85, 60), ratings.forTitle("Octopath Traveler", Optional.empty()));
            assertEquals(new IgdbRatings.Found(85, 60), ratings.forTitle("Octopath Traveler", Optional.empty()));
            assertEquals(List.of("id.twitch.tv null", "api.igdb.com Bearer t1", "api.igdb.com Bearer t1"), igdb.calls, "one token for both");
            igdb.rejectOnce = true;
            assertEquals(new IgdbRatings.Found(85, 60), ratings.forTitle("Octopath Traveler", Optional.empty()));
            assertEquals("api.igdb.com Bearer t5", igdb.calls.getLast(), "a fresh token after the 401");
        }
    }

    @Test void withoutBothSettingsThereIsNoClient() {
        assertTrue(IgdbRatings.fromEnvironment(name -> null, "test").isEmpty());
        assertTrue(IgdbRatings.fromEnvironment(name -> name.equals("IGDB_CLIENT_ID") ? "id" : " ", "test").isEmpty());
        assertTrue(IgdbRatings.fromEnvironment(name -> "x", "test").isPresent());
    }
}
