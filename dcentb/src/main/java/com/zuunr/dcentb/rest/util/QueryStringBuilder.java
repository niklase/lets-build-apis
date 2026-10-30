package com.zuunr.dcentb.rest.util;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * Builds a query string from a multi-value params object (the same shape
 * OASRequestDeserializer produces on request.query: each key maps to a JsonArray of
 * string values). Each value is URL-encoded individually; multiple values for the same
 * key are joined with a literal "," (left unencoded), e.g. {"orderBy": ["teacherId desc",
 * "name"]} becomes "orderBy=teacherId+desc,name".
 */
public final class QueryStringBuilder {

    private QueryStringBuilder() {
    }

    public static String build(JsonObject multiValueParams) {
        return multiValueParams.keySet().stream()
                .map(name -> name + "=" + encodeValues(multiValueParams.get(name).getJsonArray()))
                .collect(Collectors.joining("&"));
    }

    private static String encodeValues(JsonArray values) {
        return values.stream()
                .map(QueryStringBuilder::encode)
                .collect(Collectors.joining(","));
    }

    private static String encode(JsonValue value) {
        return URLEncoder.encode(asText(value), StandardCharsets.UTF_8);
    }

    private static String asText(JsonValue value) {
        if (value.isString()) {
            return value.getString();
        }
        if (value.isBoolean()) {
            return value.getBoolean().toString();
        }
        return String.valueOf(value.getLong());
    }
}
