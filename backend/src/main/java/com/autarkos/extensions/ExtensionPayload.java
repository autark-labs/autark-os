package com.autarkos.extensions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import tools.jackson.databind.util.StdConverter;

// The agent contract uses Jackson 2 trees. Spring MVC uses Jackson 3.
public final class ExtensionPayload extends StdConverter<JsonNode, Object> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public Object convert(JsonNode value) {
        return MAPPER.convertValue(value, Object.class);
    }
}
