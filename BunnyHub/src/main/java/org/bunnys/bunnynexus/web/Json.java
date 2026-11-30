package org.bunnys.bunnynexus.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/** JSON for the API (section 5.2), only ever from the dedicated DTO records. Never embedded in HTML (section 8.4). */
final class Json {
    private Json() {}

    private static final ObjectMapper MAPPER = new ObjectMapper().disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);

    record Error(String error) {}
    record BadRequest(String error, String field) {}
    record Limited(String error, long retryAfter) {}

    static byte[] bytes(Object dto) {
        try {
            return MAPPER.writeValueAsBytes(dto);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not write JSON for " + dto.getClass().getSimpleName());
        }
    }
}
