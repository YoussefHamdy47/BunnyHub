package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;

/**
 * JSON for the Bot API (section 5.1), written only from dedicated DTO records and read into them strictly: an unknown
 * field is refused, so a typo never silently does nothing.
 */
public final class Json {
    private Json() {}

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** A body that could not be read; {@code field} is the JSON path of the problem ("" for the whole body). */
    public static final class BadJson extends Exception {
        public final String field;
        BadJson(String field) {
            super("Bad JSON", null, false, false);
            // The path is built from the caller's keys: keep it printable and short before it reaches an error message.
            String safe = field.replaceAll("[^A-Za-z0-9_.\\[\\]-]", "?");
            this.field = safe.length() > 64 ? safe.substring(0, 64) + "…" : safe;
        }
    }

    public static byte[] bytes(Object dto) {
        try {
            return MAPPER.writeValueAsBytes(dto);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not write JSON for " + dto.getClass().getSimpleName());
        }
    }

    public static <T> T read(byte[] body, Class<T> type) throws BadJson {
        try {
            T value = MAPPER.readValue(body, type);
            if (value == null) throw new BadJson("");
            return value;
        } catch (JsonMappingException e) {
            throw new BadJson(path(e));
        } catch (IOException e) {
            throw new BadJson("");
        }
    }

    private static String path(JsonMappingException e) {
        StringBuilder out = new StringBuilder();
        for (var ref : e.getPath()) {
            if (ref.getFieldName() != null) out.append(out.isEmpty() ? "" : ".").append(ref.getFieldName());
            else if (ref.getIndex() >= 0) out.append('[').append(ref.getIndex()).append(']');
        }
        return out.toString();
    }
}
