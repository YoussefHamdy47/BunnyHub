package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RouterTest {
    private static final Router.Handler OK = r -> WebResponse.text(200, "ok");

    private static Router router() {
        return new Router().param("store", Set.of("steam", "epic")::contains)
                .get("/", Router.RouteClass.PAGE, OK)
                .get("/free-games/{store}", Router.RouteClass.PAGE, r -> WebResponse.text(200, "store"))
                .get("/free-games/history", Router.RouteClass.PAGE, r -> WebResponse.text(200, "history"))
                .add("POST", "/form", Router.RouteClass.PAGE, OK);
    }

    @Test void matchesLiteralsAndValidatedParameters() {
        var match = assertInstanceOf(Router.Match.class, router().match("GET", "/free-games/steam"));
        assertEquals(Map.of("store", "steam"), match.params());
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/free-games/unknown"), "unknown store is a 404");
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/free-games/Steam"), "case-sensitive");
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/free-games/"), "empty parameter");
        assertInstanceOf(Router.NotFound.class, router().match("GET", "/free-games/steam/more"));
        assertInstanceOf(Router.Match.class, router().match("GET", "/"));
    }

    @Test void literalSegmentsWinOverParameters() throws Exception {
        var match = assertInstanceOf(Router.Match.class, router().match("GET", "/free-games/history"));
        assertEquals("history", match.route().handler().handle(null).bodyText());
    }

    @Test void headUsesGetRoutesAndOtherMethodsGet405() {
        assertInstanceOf(Router.Match.class, router().match("HEAD", "/free-games/epic"));
        var refused = assertInstanceOf(Router.MethodNotAllowed.class, router().match("POST", "/"));
        assertEquals("GET, HEAD", refused.allow());
        assertEquals("POST", assertInstanceOf(Router.MethodNotAllowed.class, router().match("GET", "/form")).allow());
    }

    @Test void parametersNeedAValidator() {
        assertThrows(IllegalArgumentException.class, () -> new Router().get("/x/{id}", Router.RouteClass.PAGE, OK));
    }
}
