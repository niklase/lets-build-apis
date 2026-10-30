package com.zuunr.dcentb.rest.util;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QueryStringBuilderTest {

    @Test
    void encodesEachValueAndJoinsMultiValuesWithAComma() {
        JsonObject query = JsonObject.EMPTY
                .put("offset", JsonArray.of("60"))
                .put("limit", JsonArray.of("20"))
                .put("orderBy", JsonArray.of("teacherId desc", "name"));

        assertEquals("offset=60&limit=20&orderBy=teacherId+desc,name", QueryStringBuilder.build(query));
    }

    @Test
    void buildsEmptyStringForEmptyParams() {
        assertEquals("", QueryStringBuilder.build(JsonObject.EMPTY));
    }
}
