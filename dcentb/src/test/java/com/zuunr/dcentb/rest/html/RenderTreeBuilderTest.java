package com.zuunr.dcentb.rest.html;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Covers RenderTreeBuilder's node shape directly - no FreeMarker/template involved, which is
 * the whole point of the HtmlViewModelBuilder/FreemarkerRenderer split (see
 * html-ui-rendering-design.md section 9's rendering rewrite): this logic is exactly as
 * debuggable/testable as it was when ValueRenderer emitted HTML strings instead of nodes.
 */
class RenderTreeBuilderTest {

    private static final JsonObject EN_US = JsonObject.EMPTY.put("accept-language", JsonArray.of("en-US"));

    @Test
    @DisplayName("an object with a resolved x-ui produces children in that order, with labels")
    void objectProducesChildrenInXUiOrderWithLabels() {
        JsonValue value = JsonValueFactory.create("""
                {"title": "Buy oat milk", "done": false}
                """);
        JsonValue schema = JsonValueFactory.create("""
                {"x-ui": {"properties": [
                  {"name": "title", "displayName": {"en_US": "Title"}},
                  {"name": "done", "displayName": {"en_US": "Done"}}
                ]}}
                """);

        JsonObject node = RenderTreeBuilder.buildNode(value, schema, null, JsonObject.EMPTY, EN_US);

        assertEquals("object", node.get("type").getString());
        JsonArray children = node.get("children").getJsonArray();
        assertEquals("Title", children.get(0).get("label").getString());
        assertEquals("Buy oat milk", children.get(0).get("value").getString());
        assertEquals("Done", children.get(1).get("label").getString());
        assertEquals("false", children.get(1).get("value").getString());
    }

    @Test
    @DisplayName("a property named \"href\" is flagged isHref")
    void hrefPropertyIsFlagged() {
        JsonValue value = JsonValueFactory.create("""
                {"href": "/todos/123"}
                """);

        JsonObject node = RenderTreeBuilder.buildNode(value, null, null, JsonObject.EMPTY, JsonObject.EMPTY);

        JsonObject hrefChild = node.get("children").getJsonArray().get(0).getJsonObject();
        assertEquals(true, hrefChild.get("isHref").getBoolean());
        assertEquals("/todos/123", hrefChild.get("value").getString());
    }

    @Test
    @DisplayName("without a resolved schema, falls back to the value's own key order and raw keys as labels")
    void schemaLessFallsBackToRawKeys() {
        JsonValue value = JsonValueFactory.create("""
                {"errors": ["title is required"]}
                """);

        JsonObject node = RenderTreeBuilder.buildNode(value, null, null, JsonObject.EMPTY, JsonObject.EMPTY);

        JsonObject errorsChild = node.get("children").getJsonArray().get(0).getJsonObject();
        assertEquals("errors", errorsChild.get("label").getString());
        assertEquals("array", errorsChild.get("type").getString());
        assertEquals("title is required", errorsChild.get("children").getJsonArray().get(0).get("value").getString());
    }

    @Test
    @DisplayName("a nested object gets its own x-ui-driven children, independent of the parent")
    void nestedObjectUsesItsOwnXUi() {
        JsonValue value = JsonValueFactory.create("""
                {"classSummary": {"studentCount": 24, "atRiskCount": 3}}
                """);
        JsonValue schema = JsonValueFactory.create("""
                {
                  "properties": {
                    "classSummary": {
                      "x-ui": {"properties": [
                        {"name": "studentCount", "displayName": {"en_US": "Student count"}},
                        {"name": "atRiskCount", "displayName": {"en_US": "At risk"}}
                      ]}
                    }
                  }
                }
                """);

        JsonObject node = RenderTreeBuilder.buildNode(value, schema, null, JsonObject.EMPTY, EN_US);

        JsonObject classSummary = node.get("children").getJsonArray().get(0).getJsonObject();
        JsonArray nestedChildren = classSummary.get("children").getJsonArray();
        assertEquals("Student count", nestedChildren.get(0).get("label").getString());
        assertEquals("At risk", nestedChildren.get(1).get("label").getString());
    }

    @Test
    @DisplayName("an empty array has no children")
    void emptyArrayHasNoChildren() {
        JsonValue value = JsonValueFactory.create("""
                {"tags": []}
                """);

        JsonObject node = RenderTreeBuilder.buildNode(value, null, null, JsonObject.EMPTY, JsonObject.EMPTY);

        JsonObject tagsChild = node.get("children").getJsonArray().get(0).getJsonObject();
        assertEquals("array", tagsChild.get("type").getString());
        assertEquals(0, tagsChild.get("children").getJsonArray().size());
    }

    @Test
    @DisplayName("null has no \"value\" key at all - the template decides how to show that")
    void nullHasNoValueKey() {
        JsonObject node = RenderTreeBuilder.buildNode(JsonValue.NULL, null, null, JsonObject.EMPTY, JsonObject.EMPTY);

        assertEquals("scalar", node.get("type").getString());
        assertNull(node.get("value"));
    }

    @Test
    @DisplayName("a $ref'd schema is resolved against componentSchemas before reading its x-ui")
    void refSchemaIsResolved() {
        JsonValue value = JsonValueFactory.create("""
                {"id": "abc", "createdAt": "2026-01-01"}
                """);
        JsonValue schema = JsonValueFactory.create("""
                {"$ref": "#/components/schemas/Meta"}
                """);
        JsonObject componentSchemas = JsonValueFactory.create("""
                {"Meta": {"x-ui": {"properties": [
                  {"name": "createdAt", "displayName": {"en_US": "Created"}},
                  {"name": "id", "displayName": {"en_US": "Id"}}
                ]}}}
                """).getJsonObject();

        JsonObject node = RenderTreeBuilder.buildNode(value, schema, null, componentSchemas, EN_US);

        JsonArray children = node.get("children").getJsonArray();
        assertEquals("Created", children.get(0).get("label").getString());
        assertEquals("Id", children.get(1).get("label").getString());
    }
}
