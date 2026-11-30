package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Section 5.1: unknown JSON fields are refused, naming the field. */
class JsonTest {
    record Alerts(List<String> sections, int hours) {}

    private static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test void readsKnownFields() throws Json.BadJson {
        assertEquals(new Alerts(List.of("console"), 6), Json.read(b("{\"sections\":[\"console\"],\"hours\":6}"), Alerts.class));
    }

    @Test void anUnknownFieldIsRefusedByName() {
        assertEquals("sectoins", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sectoins\":[],\"hours\":1}"), Alerts.class)).field);
    }

    @Test void wrongTypesAndBrokenBodiesAreRefused() {
        assertEquals("hours", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":\"six\"}"), Alerts.class)).field);
        assertEquals("hours", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":null}"), Alerts.class)).field);
        assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[]"), Alerts.class));
        assertThrows(Json.BadJson.class, () -> Json.read(b("{} {}"), Alerts.class));
        assertThrows(Json.BadJson.class, () -> Json.read(b("null"), Alerts.class));
    }

    @Test void errorsHaveOneShape() {
        assertEquals("{\"error\":\"bad_request\",\"message\":\"hours must be 1 to 24.\"}", ApiErrors.badRequest("hours must be 1 to 24.").bodyText());
        assertEquals("{\"error\":\"rate_limited\",\"message\":\"Too many requests. Try again in 3 s.\",\"retryAfter\":3}", ApiErrors.limited(3).bodyText());
        assertEquals(0, ApiErrors.unsigned().body().length);
    }
}
