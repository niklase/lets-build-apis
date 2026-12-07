package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers FormModelBuilder's recursive field-tree shape directly - no FreeMarker involved,
 * same split rationale as RenderTreeBuilderTest/HtmlViewModelBuilderTest (see
 * html-ui-rendering-design.md's full-CRUD-HTML-UI extension, section 12).
 */
class FormModelBuilderTest {

    private static final JsonObject NO_HEADERS = JsonObject.EMPTY;
    private static final JsonObject EN_US = JsonObject.EMPTY.put("accept-language", JsonArray.of("en-US"));

    @Test
    @DisplayName("fields render in x-ui order with labels, type-appropriate widgets, and pre-filled values")
    void fieldsRenderInOrderWithWidgetsAndValues() {
        JsonValue schema = JsonValueFactory.create("""
                {
                  "x-ui": {"properties": [
                    {"name": "title", "displayName": {"en_US": "Title"}},
                    {"name": "done", "displayName": {"en_US": "Done"}}
                  ]},
                  "properties": {
                    "title": {"type": "string"},
                    "done": {"type": "boolean"}
                  },
                  "required": ["title"]
                }
                """);
        JsonValue currentValue = JsonValueFactory.create("""
                {"title": "Buy oat milk", "done": true}
                """);

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, currentValue, null, EN_US);

        JsonArray fields = model.get("fields").getJsonArray();
        JsonObject title = fields.get(0).getJsonObject();
        assertEquals("Title", title.get("label").getString());
        assertEquals("text", title.get("widget").getString());
        assertEquals("title", title.get("name").getString());
        assertTrue(title.get("required").getBoolean());
        assertEquals("Buy oat milk", title.get("value").getString());

        JsonObject done = fields.get(1).getJsonObject();
        assertEquals("checkbox", done.get("widget").getString());
        assertTrue(done.get("checked").getBoolean());
        assertFalse(done.get("required").getBoolean());
    }

    @Test
    @DisplayName("a readOnly property is dropped from the field set entirely")
    void readOnlyPropertyIsDropped() {
        JsonValue schema = JsonValueFactory.create("""
                {
                  "properties": {
                    "title": {"type": "string"},
                    "meta": {"type": "object", "readOnly": true, "properties": {"id": {"type": "string"}}}
                  }
                }
                """);

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, JsonValue.NULL, null, NO_HEADERS);

        JsonArray fields = model.get("fields").getJsonArray();
        assertEquals(1, fields.size());
        assertEquals("title", fields.get(0).get("name").getString());
    }

    @Test
    @DisplayName("an object field whose every child is readOnly collapses away entirely, not as an empty section")
    void objectWithAllReadOnlyChildrenCollapses() {
        JsonValue schema = JsonValueFactory.create("""
                {
                  "properties": {
                    "title": {"type": "string"},
                    "meta": {
                      "type": "object",
                      "properties": {
                        "id": {"type": "string", "readOnly": true},
                        "href": {"type": "string", "readOnly": true}
                      }
                    }
                  }
                }
                """);

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, JsonValue.NULL, null, NO_HEADERS);

        JsonArray fields = model.get("fields").getJsonArray();
        assertEquals(1, fields.size());
        assertEquals("title", fields.get(0).get("name").getString());
    }

    @Test
    @DisplayName("a nested array-of-objects produces one itemFields entry per existing row, bracket-path named, plus a blank __INDEX__ template")
    void arrayOfObjectsProducesRowsAndTemplate() {
        JsonValue schema = JsonValueFactory.create("""
                {
                  "properties": {
                    "subtasks": {
                      "type": "array",
                      "items": {
                        "type": "object",
                        "properties": {"title": {"type": "string"}, "done": {"type": "boolean"}}
                      }
                    }
                  }
                }
                """);
        JsonValue currentValue = JsonValueFactory.create("""
                {"subtasks": [{"title": "Buy milk", "done": false}]}
                """);

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, currentValue, null, NO_HEADERS);

        JsonObject subtasks = model.get("fields").getJsonArray().get(0).getJsonObject();
        assertEquals("array", subtasks.get("kind").getString());

        JsonArray itemFields = subtasks.get("itemFields").getJsonArray();
        assertEquals(1, itemFields.size());
        JsonObject row0 = itemFields.get(0).getJsonObject();
        assertEquals("object", row0.get("kind").getString());
        JsonObject row0Title = row0.get("fields").getJsonArray().get(0).getJsonObject();
        assertEquals("subtasks[0][title]", row0Title.get("name").getString());
        assertEquals("Buy milk", row0Title.get("value").getString());

        JsonObject template = subtasks.get("itemTemplate").getJsonObject();
        JsonObject templateTitle = template.get("fields").getJsonArray().get(0).getJsonObject();
        assertEquals("subtasks[__INDEX__][title]", templateTitle.get("name").getString());
        assertNull(templateTitle.get("value"));
    }

    @Test
    @DisplayName("a nested array error pointer maps to its bracket-path field; an unmatched error lands in generalErrors")
    void errorsMapToBracketPathsOrGeneralErrors() {
        JsonValue schema = JsonValueFactory.create("""
                {
                  "properties": {
                    "subtasks": {
                      "type": "array",
                      "items": {"type": "object", "properties": {"title": {"type": "string"}}}
                    }
                  }
                }
                """);
        JsonValue currentValue = JsonValueFactory.create("""
                {"subtasks": [{"title": ""}]}
                """);
        JsonObject errorsEnvelope = JsonValueFactory.create("""
                {"errors": [
                  {"field": "/request/body/subtasks/0/title", "violations": [{"keyword": "description", "value": "title is required"}]},
                  {"field": "/request/body/currentState", "violations": [{"keyword": "description", "value": "conflict"}]}
                ]}
                """).getJsonObject();

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, currentValue, errorsEnvelope, NO_HEADERS);

        JsonObject subtasks = model.get("fields").getJsonArray().get(0).getJsonObject();
        JsonObject row0Title = subtasks.get("itemFields").getJsonArray().get(0).get("fields").getJsonArray().get(0).getJsonObject();
        assertEquals("title is required", row0Title.get("error").getString());

        JsonArray generalErrors = model.get("generalErrors").getJsonArray();
        assertEquals(1, generalErrors.size());
        assertEquals("conflict", generalErrors.get(0).getString());
    }

    @Test
    @DisplayName("an error pointer outside \"/request/body\" is also a general error, never silently dropped")
    void pointerOutsideRequestBodyIsGeneralError() {
        JsonValue schema = JsonObject.EMPTY.put("properties", JsonObject.EMPTY.put("title", JsonObject.EMPTY.put("type", "string"))).jsonValue();
        JsonObject errorsEnvelope = JsonValueFactory.create("""
                {"errors": [{"field": "/somewhere/else", "violations": [{"keyword": "description", "value": "something else failed"}]}]}
                """).getJsonObject();

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, JsonValue.NULL, errorsEnvelope, NO_HEADERS);

        assertEquals("something else failed", model.get("generalErrors").getJsonArray().get(0).getString());
    }

    @Test
    @DisplayName("an enum property infers the \"select\" widget and carries its options")
    void enumPropertyIsSelectWithOptions() {
        JsonValue schema = JsonValueFactory.create("""
                {"properties": {"status": {"type": "string", "enum": ["OPEN", "CLOSED"]}}}
                """);

        JsonObject model = FormModelBuilder.build(schema, JsonObject.EMPTY, JsonValue.NULL, null, NO_HEADERS);

        JsonObject status = model.get("fields").getJsonArray().get(0).getJsonObject();
        assertEquals("select", status.get("widget").getString());
        assertEquals("OPEN", status.get("options").getJsonArray().get(0).getString());
    }
}
