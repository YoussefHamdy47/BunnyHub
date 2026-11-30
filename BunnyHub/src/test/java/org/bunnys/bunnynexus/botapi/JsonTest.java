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

    /** Pentest finding: no scalar coercion. */
    @Test void stringsAreNotNumbersAndFloatsAreNotIntegers() {
        assertEquals("hours", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":\"1\"}"), Alerts.class)).field);
        assertEquals("hours", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":1.9}"), Alerts.class)).field);
        assertEquals("hours", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":1.0}"), Alerts.class)).field);
        assertEquals("hours", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":true}"), Alerts.class)).field);
        assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[1],\"hours\":1}"), Alerts.class), "a number is not a string");
        assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":\"\",\"hours\":1}"), Alerts.class), "an empty string is not a list");
    }

    @Test void duplicateKeysAreRefused() {
        assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[],\"hours\":1,\"hours\":24}"), Alerts.class));
    }

    /** Pentest finding: strictly valid UTF-8 only. */
    @Test void onlyStrictUtf8IsAccepted() throws Json.BadJson {
        assertThrows(Json.BadJson.class, () -> Json.read(utf16("{\"sections\":[],\"hours\":1}"), Alerts.class), "UTF-16 with a BOM");
        assertThrows(Json.BadJson.class, () -> Json.read("{\"sections\":[],\"hours\":1}".getBytes(StandardCharsets.UTF_16LE), Alerts.class), "UTF-16 without a BOM");
        assertThrows(Json.BadJson.class, () -> Json.read("{\"sections\":[],\"hours\":1}".getBytes(StandardCharsets.UTF_16BE), Alerts.class), "UTF-16BE");
        byte[] bom = b("\uFEFF{\"sections\":[],\"hours\":1}");
        assertThrows(Json.BadJson.class, () -> Json.read(bom, Alerts.class), "a UTF-8 byte order mark");
        assertThrows(Json.BadJson.class, () -> Json.read(bytes("{\"sections\":[\"", new byte[]{(byte) 0xC3, (byte) 0x28}, "\"],\"hours\":1}"), Alerts.class), "invalid bytes");
        assertThrows(Json.BadJson.class, () -> Json.read(bytes("{\"sections\":[\"", new byte[]{(byte) 0xC0, (byte) 0xAF}, "\"],\"hours\":1}"), Alerts.class), "overlong encoding");
        assertThrows(Json.BadJson.class, () -> Json.read(bytes("{\"sections\":[\"", new byte[]{(byte) 0xED, (byte) 0xA0, (byte) 0x80}, "\"],\"hours\":1}"), Alerts.class), "an encoded surrogate");
        assertEquals("sections[0]", assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[\"\\ud800\"],\"hours\":1}"), Alerts.class)).field, "a lone high surrogate escape");
        assertThrows(Json.BadJson.class, () -> Json.read(b("{\"sections\":[\"\\udc00x\"],\"hours\":1}"), Alerts.class), "a lone low surrogate escape");
        assertThrows(Json.BadJson.class, () -> Json.read(b("{\"\\ud800\":1,\"sections\":[],\"hours\":1}"), Alerts.class), "a lone surrogate in a key");
        assertEquals(new Alerts(List.of("🎮 café"), 1), Json.read(b("{\"sections\":[\"🎮 café\"],\"hours\":1}"), Alerts.class), "real UTF-8 is fine");
        assertEquals(new Alerts(List.of("🎮"), 1), Json.read(b("{\"sections\":[\"\\ud83c\\udfae\"],\"hours\":1}"), Alerts.class), "a paired escape is fine");
    }

    static byte[] bytes(String before, byte[] middle, String after) {
        byte[] a = b(before), c = b(after), out = new byte[a.length + middle.length + c.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(middle, 0, out, a.length, middle.length);
        System.arraycopy(c, 0, out, a.length + middle.length, c.length);
        return out;
    }

    static byte[] utf16(String s) {
        byte[] body = s.getBytes(StandardCharsets.UTF_16LE), out = new byte[body.length + 2];
        out[0] = (byte) 0xFF;
        out[1] = (byte) 0xFE;
        System.arraycopy(body, 0, out, 2, body.length);
        return out;
    }

    @Test void errorsHaveOneShape() {
        assertEquals("{\"error\":\"bad_request\",\"message\":\"hours must be 1 to 24.\"}", ApiErrors.badRequest("hours must be 1 to 24.").bodyText());
        assertEquals("{\"error\":\"rate_limited\",\"message\":\"Too many requests. Try again in 3 s.\",\"retryAfter\":3}", ApiErrors.limited(3).bodyText());
        assertEquals(0, ApiErrors.unsigned().body().length);
    }
}
