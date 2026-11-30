package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RouterTest {
    private static final Router.Handler OK = r -> ApiResponse.json(200, "{}".getBytes());
    private static final RateLimiter.Limit L = RateLimiter.Limit.USER_READ;

    private static Router router() {
        return new Router().param("guildId", id -> id.matches("[0-9]{17,20}"))
                .get("/internal/v1/guilds/{guildId}", Router.Kind.SESSION, L, OK)
                .get("/internal/v1/guilds/mine", Router.Kind.SESSION, L, r -> ApiResponse.json(200, "\"mine\"".getBytes()))
                .add("PUT", "/internal/v1/guilds/{guildId}", Router.Kind.WRITE, RateLimiter.Limit.GUILD_WRITE, OK);
    }

    @Test void matchesLiteralsAndValidatedParameters() {
        var match = assertInstanceOf(Router.Match.class, router().match("GET", "/internal/v1/guilds/123456789012345678"));
        assertEquals(Map.of("guildId", "123456789012345678"), match.params());
        assertEquals(Router.Kind.SESSION, match.route().kind());
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/internal/v1/guilds/abc"), "bad id is a 404");
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/internal/v1/guilds/"));
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/internal/v1/guilds/123456789012345678/more"));
    }

    @Test void literalSegmentsWinOverParameters() throws Exception {
        var match = assertInstanceOf(Router.Match.class, router().match("GET", "/internal/v1/guilds/mine"));
        assertEquals("\"mine\"", match.route().handler().handle(null).bodyText());
    }

    @Test void otherMethodsGet405WithAllow() {
        var refused = assertInstanceOf(Router.MethodNotAllowed.class, router().match("DELETE", "/internal/v1/guilds/123456789012345678"));
        assertEquals("GET, PUT", refused.allow());
        assertInstanceOf(Router.MethodNotAllowed.class, router().match("HEAD", "/internal/v1/guilds/123456789012345678"), "no HEAD");
    }

    @Test void parametersNeedAValidatorAndMethodsAreSection51() {
        assertThrows(IllegalArgumentException.class, () -> new Router().get("/x/{id}", Router.Kind.PUBLIC, L, OK));
        assertThrows(IllegalArgumentException.class, () -> new Router().add("PATCH", "/x", Router.Kind.WRITE, L, OK));
    }
}
