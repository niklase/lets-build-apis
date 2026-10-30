package com.zuunr.dcentb.rest.html;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.util.ArrayList;
import java.util.List;

/**
 * The one recursive "build a render node" function used everywhere a value needs rendering -
 * the detail view, each column of the list view, and (via HtmlViewModelBuilder) the FreeMarker
 * model itself - see html-ui-rendering-design.md section 9. Produces a uniform, type-tagged
 * tree ({@code {"type": "object"|"array"|"scalar", "label", "value", "children", "isHref"}})
 * for a single generic recursive macro (templates/html-ui/value.ftlh) to walk - deliberately
 * not HTML, so none of this needs FreeMarker (or any templating engine at all) to unit test.
 * <p>
 * A resolved schema (completed by EffectiveXUi, with its own "x-ui.properties" already in
 * place) drives order and labels when one is available; without one (an error body, or any
 * schema-less fallback) it degrades gracefully to the value's own natural key order and raw
 * keys as labels - still correct, just undecorated.
 */
public final class RenderTreeBuilder {

    private RenderTreeBuilder() {
    }

    public static JsonObject buildNode(JsonValue value, JsonValue schema, String propertyName,
                                        JsonObject componentSchemas, JsonObject requestHeaders) {
        if (value == null || value.isNull()) {
            return JsonObject.EMPTY.put("type", "scalar").put("isHref", false);
        }
        if (value.isJsonObject()) {
            return buildObjectNode(value.getJsonObject(), SchemaRef.resolve(schema, componentSchemas), componentSchemas, requestHeaders);
        }
        if (value.isJsonArray()) {
            return buildArrayNode(value.getJsonArray(), SchemaRef.resolve(schema, componentSchemas), componentSchemas, requestHeaders);
        }
        return buildScalarNode(value, propertyName);
    }

    private static JsonObject buildObjectNode(JsonObject object, JsonObject resolvedSchema,
                                                JsonObject componentSchemas, JsonObject requestHeaders) {
        JsonArray xUiProperties = resolvedSchema == null ? null
                : resolvedSchema.get(JsonArray.of("x-ui", "properties"), JsonValue.NULL).getJsonArray();

        List<String> names = new ArrayList<>();
        if (xUiProperties != null) {
            for (JsonValue entry : xUiProperties) {
                names.add(entry.get("name").getString());
            }
        } else {
            names.addAll(object.keySet());
        }

        JsonArray children = JsonArray.EMPTY;
        for (String name : names) {
            JsonValue childValue = object.get(name);
            if (childValue == null) {
                continue; // absent from this (possibly role-filtered) body - not an error, see design doc section 3
            }
            String label = DisplayNameResolver.resolve(requestHeaders, displayNameOf(name, xUiProperties), name);
            JsonValue childSchema = resolvedSchema == null ? null : resolvedSchema.get(JsonArray.of("properties", name));
            JsonObject childNode = buildNode(childValue, childSchema, name, componentSchemas, requestHeaders).put("label", label);
            children = children.add(childNode);
        }

        return JsonObject.EMPTY.put("type", "object").put("children", children);
    }

    /** Also used by HtmlViewModelBuilder to resolve column headers for the list view. */
    public static JsonValue displayNameOf(String propertyName, JsonArray xUiProperties) {
        if (xUiProperties == null) {
            return null;
        }
        for (JsonValue entry : xUiProperties) {
            if (propertyName.equals(entry.get("name").getString())) {
                return entry.get("displayName");
            }
        }
        return null;
    }

    private static JsonObject buildArrayNode(JsonArray array, JsonObject resolvedArraySchema,
                                              JsonObject componentSchemas, JsonObject requestHeaders) {
        JsonValue itemsSchema = resolvedArraySchema == null ? null : resolvedArraySchema.get("items");
        JsonArray children = JsonArray.EMPTY;
        for (JsonValue element : array) {
            children = children.add(buildNode(element, itemsSchema, null, componentSchemas, requestHeaders));
        }
        return JsonObject.EMPTY.put("type", "array").put("children", children);
    }

    private static JsonObject buildScalarNode(JsonValue value, String propertyName) {
        boolean isHref = "href".equals(propertyName) && value.isString();
        JsonObject node = JsonObject.EMPTY.put("type", "scalar").put("isHref", isHref);
        if (value.isString()) {
            return node.put("value", value.getString());
        }
        if (value.isBoolean()) {
            return node.put("value", value.getBoolean() ? "true" : "false");
        }
        return node.put("value", String.valueOf(value.getValue()));
    }
}
