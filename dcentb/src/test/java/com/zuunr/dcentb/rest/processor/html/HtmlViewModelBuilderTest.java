package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers HtmlViewModelBuilder.build - the plain-Java step that turns "config" (merged with the
 * live requestContext, as HtmlRenderingProcessor does) into the small, FreeMarker-ready model.
 * No FreeMarker involved: asserting on the model's structure here is easier to debug than
 * asserting on rendered HTML, which is the point of this split (design doc section 9).
 */
class HtmlViewModelBuilderTest {

    private static JsonObject rawModel(JsonValue responseSchema, String uri, int status, JsonValue body) {
        String path = uri.split("\\?")[0];
        return JsonObject.EMPTY
                .put("method", "get")
                .put("path", path)
                .put("operation", JsonObject.EMPTY.put("summary", "List todos").put("responses",
                        JsonObject.EMPTY.put(String.valueOf(status), JsonObject.EMPTY.put("content",
                                JsonObject.EMPTY.put("application/json", JsonObject.EMPTY.put("schema", responseSchema))))))
                .put("components", JsonObject.EMPTY.put("schemas", JsonObject.EMPTY))
                .put("request", JsonObject.EMPTY.put("uri", uri).put("headers",
                        JsonObject.EMPTY.put("accept-language", JsonArray.of("en-US"))))
                .put("response", JsonObject.EMPTY.put("status", status).put("body", body));
    }

    @Test
    @DisplayName("a collection body (\"items\") produces columns from the item schema's x-ui")
    void collectionProducesColumnsFromItemSchema() {
        JsonValue itemSchema = JsonValueFactory.create("""
                {"x-ui": {"properties": [
                  {"name": "title", "displayName": {"en_US": "Title"}},
                  {"name": "done", "displayName": {"en_US": "Done"}}
                ]}}
                """);
        JsonValue responseSchema = JsonObject.EMPTY.put("type", "object")
                .put("properties", JsonObject.EMPTY.put("items", JsonObject.EMPTY.put("type", "array").put("items", itemSchema))).jsonValue();
        JsonValue body = JsonValueFactory.create("""
                {"items": [{"title": "Buy oat milk", "done": false}]}
                """);

        JsonObject model = HtmlViewModelBuilder.build(rawModel(responseSchema, "/todos", 200, body));

        assertEquals("collection", model.get("viewType").getString());
        JsonArray columns = model.get("columns").getJsonArray();
        assertEquals("Title", columns.get(0).get("label").getString());
        assertEquals("Done", columns.get(1).get("label").getString());
        JsonArray firstRow = model.get("rows").getJsonArray().get(0).getJsonArray();
        assertEquals("Buy oat milk", firstRow.get(0).get("value").getString());
    }

    @Test
    @DisplayName("a row whose item has meta.href is reflected in rowHrefs")
    void rowHrefComesFromMetaHref() {
        JsonValue body = JsonValueFactory.create("""
                {"items": [{"title": "Buy oat milk", "meta": {"href": "/todos/123"}}]}
                """);

        JsonObject model = HtmlViewModelBuilder.build(rawModel(JsonObject.EMPTY.jsonValue(), "/todos", 200, body));

        assertEquals("/todos/123", model.get("rowHrefs").getJsonArray().get(0).getString());
    }

    @Test
    @DisplayName("a single item (not a collection) is viewType \"item\" with a root node")
    void singleItemIsItemView() {
        JsonValue body = JsonValueFactory.create("""
                {"title": "Buy oat milk"}
                """);

        JsonObject model = HtmlViewModelBuilder.build(rawModel(JsonObject.EMPTY.jsonValue(), "/todos/123", 200, body));

        assertEquals("item", model.get("viewType").getString());
        assertEquals("object", model.get("root").get("type").getString());
    }

    @Test
    @DisplayName("a 403 is viewType \"error\" with \"Forbidden\"")
    void forbiddenIsErrorView() {
        JsonObject model = HtmlViewModelBuilder.build(rawModel(JsonObject.EMPTY.jsonValue(), "/todos", 403, JsonValue.NULL));

        assertEquals("error", model.get("viewType").getString());
        assertEquals("Forbidden", model.get("errorTitle").getString());
    }

    @Test
    @DisplayName("a 404 is viewType \"error\" with \"Not found\"")
    void notFoundIsErrorView() {
        JsonObject model = HtmlViewModelBuilder.build(rawModel(JsonObject.EMPTY.jsonValue(), "/todos/x", 404, JsonValue.NULL));

        assertEquals("Not found", model.get("errorTitle").getString());
    }

    @Test
    @DisplayName("no pagination heuristic: a collection response with no sibling link renders no \"extraNode\" at all")
    void noServerProvidedLinkMeansNoExtraNode() {
        JsonValue body = JsonValueFactory.create("{\"items\": [{\"title\": \"a\"}, {\"title\": \"b\"}]}");

        JsonObject model = HtmlViewModelBuilder.build(rawModel(JsonObject.EMPTY.jsonValue(), "/todos?limit=2&offset=2", 200, body));

        assertTrue(model.get("extraNode").isNull());
    }

    @Test
    @DisplayName("an \"href\"-shaped sibling property of \"items\" (e.g. \"next\") renders generically as \"extraNode\", "
            + "even though the response schema's own completed x-ui.properties only ever lists \"items\"")
    void serverProvidedSiblingLinkRendersAsExtraNode() {
        JsonValue body = JsonValueFactory.create("""
                {"items": [{"title": "a"}], "next": {"href": "/todos?offset=10"}}
                """);
        // Exactly what EffectiveXUi actually bakes in for a schema that only declares
        // "items" - dcentb injects "next"/"meta.href"-shaped siblings onto collection
        // responses regardless of what the author's schema says, so this never lists them.
        JsonValue responseSchema = JsonValueFactory.create("""
                {"type": "object", "x-ui": {"properties": [{"name": "items"}]},
                 "properties": {"items": {"type": "array", "items": {}}}}
                """);

        JsonObject model = HtmlViewModelBuilder.build(rawModel(responseSchema, "/todos", 200, body));

        JsonObject extraNode = model.get("extraNode").getJsonObject();
        JsonObject nextChild = extraNode.get("children").getJsonArray().get(0).getJsonObject();
        JsonObject hrefChild = nextChild.get("children").getJsonArray().get(0).getJsonObject();
        assertTrue(hrefChild.get("isHref").getBoolean());
        assertEquals("/todos?offset=10", hrefChild.get("value").getString());
    }

    @Test
    @DisplayName("isHtmx reflects the hx-request header")
    void isHtmxReflectsHeader() {
        JsonObject raw = rawModel(JsonObject.EMPTY.jsonValue(), "/todos/123", 200, JsonValueFactory.create("{}"))
                .put(JsonArray.of("request", "headers", "hx-request"), JsonArray.of("true"));

        JsonObject model = HtmlViewModelBuilder.build(raw);

        assertTrue(model.get("isHtmx").getBoolean());
    }
}
