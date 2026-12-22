package com.autarkos.extensions;

import com.fasterxml.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonSerialize;

public record ExtensionSurfaceResult(
        @JsonSerialize(converter = ExtensionPayload.class) JsonNode payload,
        ExtensionStateStatus state) {
}
