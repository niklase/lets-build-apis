package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.DisplayNameResolver;
import com.zuunr.dcentb.rest.html.Headers;
import com.zuunr.dcentb.rest.html.QueryString;
import com.zuunr.dcentb.rest.html.RenderTreeBuilder;
import com.zuunr.dcentb.rest.html.SchemaRef;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the FreeMarker-ready view model from one merged JsonObject - "config" (the
 * per-operation config every Processor already receives, i.e.
 * {@code pathConfigMapper.getConfig(path, method).get("config")} in RequestHandlerProvider)
 * putAll'd with the live requestContext. Deliberately plain Java, taking and returning a
 * JsonObject with no FreeMarker/template dependency at all - easier to unit test and to debug
 * than digging through a template, which is the whole point of this split (see
 * html-ui-rendering-design.md section 9's rendering rewrite).
 * <p>
 * "config" keys ("x-dcentb", "info", "openapi", "security", "components", "method", "path",
 * "operation") and requestContext keys ("request", "response", "authenticatedUser", the
 * sentinel flags) don't collide today; if they ever do, config's own keys win (it's merged in
 * second - see HtmlRenderingProcessor).
 * <p>
 * Output shape:
 * <pre>
 * {
 *   "viewType": "item" | "collection" | "error",
 *   "pageTitle": "...",
 *   "isHtmx": true,
 *   "root": &lt;node&gt;,                                    // viewType "item" (includes the dashboard)
 *   "columns": [{"name", "label"}, ...], "rows": [[&lt;node&gt;, ...], ...],
 *   "rowHrefs": ["/todos/123", null, ...], "pagination": {"prevHref", "nextHref"},  // viewType "collection"
 *   "errorTitle": "...", "errorNode": &lt;node&gt;              // viewType "error"
 * }
 * </pre>
 * Every node has the uniform shape RenderTreeBuilder produces -
 * {@code {"type", "label", "value", "children", "isHref"}} - for templates/html-ui/value.ftlh's
 * one recursive macro to walk generically, regardless of which resource it came from.
 */
public final class HtmlViewModelBuilder {

    private HtmlViewModelBuilder() {
    }

    public static JsonObject build(JsonObject rawModel) {
        JsonObject request = rawModel.get("request", JsonObject.EMPTY).getJsonObject();
        JsonObject requestHeaders = request.get("headers", JsonObject.EMPTY).getJsonObject();
        JsonObject response = rawModel.get("response", JsonObject.EMPTY).getJsonObject();
        int status = response.get("status").getInteger();
        JsonObject componentSchemas = rawModel.get("components", JsonObject.EMPTY).getJsonObject()
                .get("schemas", JsonObject.EMPTY).getJsonObject();
        boolean isHtmx = Headers.first(requestHeaders, "hx-request") != null;

        if (status == 403) {
            return errorModel(isHtmx, "Forbidden", "You don't have permission to view this.");
        }
        if (status == 404) {
            return errorModel(isHtmx, "Not found", "Nothing was found at this address.");
        }
        if (status >= 400) {
            JsonObject errorNode = RenderTreeBuilder.buildNode(response.get("body"), null, null, componentSchemas, requestHeaders);
            return JsonObject.EMPTY.put("viewType", "error").put("isHtmx", isHtmx).put("pageTitle", "Error").put("errorNode", errorNode);
        }

        String pageTitle = rawModel.get(JsonArray.of("operation", "summary"), JsonValue.of("dcentb")).getString();
        JsonValue schema = responseSchemaFor(rawModel, status);
        JsonValue body = response.get("body");
        JsonObject bodyObject = body == null ? null : body.getJsonObject();
        JsonValue itemsValue = bodyObject == null ? null : bodyObject.get("items");

        if (itemsValue != null && itemsValue.isJsonArray()) {
            return collectionModel(itemsValue.getJsonArray(), schema, componentSchemas, requestHeaders, request, isHtmx, pageTitle);
        }

        JsonObject rootNode = RenderTreeBuilder.buildNode(body, schema, null, componentSchemas, requestHeaders);
        return JsonObject.EMPTY.put("viewType", "item").put("isHtmx", isHtmx).put("pageTitle", pageTitle).put("root", rootNode);
    }

    private static JsonObject errorModel(boolean isHtmx, String errorTitle, String errorMessage) {
        JsonObject messageNode = JsonObject.EMPTY.put("type", "scalar").put("isHref", false).put("value", errorMessage);
        return JsonObject.EMPTY.put("viewType", "error").put("isHtmx", isHtmx).put("pageTitle", errorTitle)
                .put("errorTitle", errorTitle).put("errorNode", messageNode);
    }

    private static JsonObject collectionModel(JsonArray items, JsonValue collectionSchema, JsonObject componentSchemas,
                                                JsonObject requestHeaders, JsonObject request, boolean isHtmx, String pageTitle) {
        JsonValue itemSchema = itemSchemaOf(collectionSchema, componentSchemas);
        JsonObject resolvedItemSchema = SchemaRef.resolve(itemSchema, componentSchemas);
        JsonArray xUiProperties = resolvedItemSchema == null ? null
                : resolvedItemSchema.get(JsonArray.of("x-ui", "properties"), JsonValue.NULL).getJsonArray();

        List<String> columnNames = new ArrayList<>();
        if (xUiProperties != null) {
            for (JsonValue entry : xUiProperties) {
                columnNames.add(entry.get("name").getString());
            }
        } else if (!items.isEmpty()) {
            JsonObject first = items.get(0).getJsonObject();
            if (first != null) {
                columnNames.addAll(first.keySet());
            }
        }

        JsonArray columns = JsonArray.EMPTY;
        for (String name : columnNames) {
            String label = DisplayNameResolver.resolve(requestHeaders, RenderTreeBuilder.displayNameOf(name, xUiProperties), name);
            columns = columns.add(JsonObject.EMPTY.put("name", name).put("label", label));
        }

        JsonArray rows = JsonArray.EMPTY;
        JsonArray rowHrefs = JsonArray.EMPTY;
        for (JsonValue itemValue : items) {
            JsonObject item = itemValue.getJsonObject();
            String href = item == null ? null : item.get(JsonArray.of("meta", "href"), JsonValue.NULL).getString();
            rowHrefs = rowHrefs.add(href == null || href.isEmpty() ? JsonValue.NULL : JsonValue.of(href));

            JsonArray row = JsonArray.EMPTY;
            for (String name : columnNames) {
                JsonValue cellValue = item == null ? null : item.get(name);
                JsonValue cellSchema = resolvedItemSchema == null ? null : resolvedItemSchema.get(JsonArray.of("properties", name));
                row = row.add(RenderTreeBuilder.buildNode(cellValue, cellSchema, name, componentSchemas, requestHeaders));
            }
            rows = rows.add(row);
        }

        return JsonObject.EMPTY
                .put("viewType", "collection")
                .put("isHtmx", isHtmx)
                .put("pageTitle", pageTitle)
                .put("columns", columns)
                .put("rows", rows)
                .put("rowHrefs", rowHrefs)
                .put("pagination", paginationModel(request, items.size()));
    }

    /** "properties.items.items" - the array property named "items", then its own "items" (array-element) schema. */
    private static JsonValue itemSchemaOf(JsonValue collectionSchema, JsonObject componentSchemas) {
        JsonObject resolved = SchemaRef.resolve(collectionSchema, componentSchemas);
        return resolved == null ? null : resolved.get(JsonArray.of("properties", "items", "items"));
    }

    private static JsonValue responseSchemaFor(JsonObject rawModel, int status) {
        return rawModel.get(JsonArray.of("operation", "responses", String.valueOf(status), "content", "application/json", "schema"));
    }

    /** "Next"/"Prev" only when the request named an explicit limit - see design doc section 6. */
    private static JsonObject paginationModel(JsonObject request, int itemCount) {
        String uri = request.get("uri", JsonValue.NULL).getString();
        if (uri == null) {
            return JsonObject.EMPTY;
        }
        String path = QueryString.pathOf(uri);
        JsonObject queryParams = QueryString.parse(uri);

        String limitParam = queryParams.get("limit", JsonValue.NULL).getString();
        if (limitParam == null) {
            return JsonObject.EMPTY;
        }
        int limit;
        try {
            limit = Integer.parseInt(limitParam);
        } catch (NumberFormatException e) {
            return JsonObject.EMPTY;
        }
        int offset = 0;
        String offsetParam = queryParams.get("offset", JsonValue.NULL).getString();
        if (offsetParam != null) {
            try {
                offset = Integer.parseInt(offsetParam);
            } catch (NumberFormatException e) {
                offset = 0;
            }
        }

        JsonObject pagination = JsonObject.EMPTY;
        if (offset > 0) {
            int prevOffset = Math.max(0, offset - limit);
            pagination = pagination.put("prevHref", path + "?limit=" + limit + "&offset=" + prevOffset);
        }
        if (itemCount == limit) {
            pagination = pagination.put("nextHref", path + "?limit=" + limit + "&offset=" + (offset + limit));
        }
        return pagination;
    }
}
