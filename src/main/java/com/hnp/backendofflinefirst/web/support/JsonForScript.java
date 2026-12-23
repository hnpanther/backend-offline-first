package com.hnp.backendofflinefirst.web.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A value as the body of {@code <script type="application/json">}. The three characters that could end
 * the element or open another leave as unicode escapes, which {@code JSON.parse} reads back unchanged.
 */
public final class JsonForScript {

    private static final ObjectMapper JSON = new ObjectMapper();

    private JsonForScript() {
    }

    public static String write(Object value) {
        try {
            return JSON.writeValueAsString(value).replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A page value could not be written as JSON", e);
        }
    }
}
