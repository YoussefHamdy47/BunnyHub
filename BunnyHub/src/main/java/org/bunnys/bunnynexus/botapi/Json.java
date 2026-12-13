package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;

/**
 * JSON for the Bot API (section 5.1), written only from dedicated DTO records and read into them strictly: an unknown
 * field is refused, so a typo never silently does nothing. Reading accepts strictly valid UTF-8 only (no other
 * encoding, no byte order mark, no invalid bytes, no unpaired surrogate even as a {@code \\u} escape), refuses
 * duplicate keys, and never coerces: {@code "1"} is not a number and {@code 1.9} is not an integer.
 */
public final class Json {
    private Json() {}

    private static final ObjectMapper MAPPER = strict(JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build());

    private static ObjectMapper strict(ObjectMapper mapper) {
        // No scalar ever becomes another kind of scalar: strings, numbers and booleans stay what they are.
        for (LogicalType type : new LogicalType[]{LogicalType.Integer, LogicalType.Float, LogicalType.Boolean, LogicalType.Textual}) {
            mapper.coercionConfigFor(type).setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Integer, type == LogicalType.Integer || type == LogicalType.Float ? CoercionAction.TryConvert : CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, type == LogicalType.Float ? CoercionAction.TryConvert : CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, type == LogicalType.Boolean ? CoercionAction.TryConvert : CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
        }
        return mapper;
    }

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
        String text = utf8(body);
        JsonNode tree;
        try {
            tree = MAPPER.readTree(text);
        } catch (JsonMappingException e) {
            throw new BadJson(path(e));
        } catch (JsonProcessingException e) {
            throw new BadJson("");
        }
        if (tree == null || tree.isMissingNode() || tree.isNull()) throw new BadJson("");
        checkText(tree, "");
        try {
            T value = MAPPER.treeToValue(tree, type);
            if (value == null) throw new BadJson("");
            return value;
        } catch (JsonMappingException e) {
            throw new BadJson(path(e));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new BadJson("");
        }
    }

    /** Strictly valid UTF-8 with no byte order mark; anything else (UTF-16, invalid or overlong bytes, encoded surrogates) is refused. */
    static String utf8(byte[] body) throws BadJson {
        if (body.length >= 3 && (body[0] & 0xFF) == 0xEF && (body[1] & 0xFF) == 0xBB && (body[2] & 0xFF) == 0xBF) throw new BadJson("");
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            throw new BadJson("");
        }
    }

    /** Refuses unpaired surrogates in any key or string value, which {@code \\u} escapes can still produce. */
    private static void checkText(JsonNode node, String path) throws BadJson {
        if (node.isTextual()) {
            if (!wellFormed(node.textValue())) throw new BadJson(path);
        } else if (node.isObject()) {
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                var e = it.next();
                String child = path.isEmpty() ? e.getKey() : path + "." + e.getKey();
                if (!wellFormed(e.getKey())) throw new BadJson(path);
                checkText(e.getValue(), child);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) checkText(node.get(i), path + "[" + i + "]");
        }
    }

    private static boolean wellFormed(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) return false;
                i++;
            } else if (Character.isLowSurrogate(c)) return false;
        }
        return true;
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
