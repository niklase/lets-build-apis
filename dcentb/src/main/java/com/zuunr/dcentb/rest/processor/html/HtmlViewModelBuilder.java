package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.CollectionVisibility;
import com.zuunr.dcentb.rest.html.DisplayNameResolver;
import com.zuunr.dcentb.rest.html.Headers;
import com.zuunr.dcentb.rest.html.QueryString;
import com.zuunr.dcentb.rest.html.RenderTreeBuilder;
import com.zuunr.dcentb.rest.html.SchemaRef;
import com.zuunr.dcentb.rest.util.CollectionNameProvider;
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
 *   "viewType": "item" | "collection" | "form" | "redirect" | "error",
 *   "pageTitle": "...",
 *   "isHtmx": true,
 *   "root": &lt;node&gt;, "selfHref", "availableActions": {"create","edit","delete"},  // viewType "item" (includes the dashboard)
 *   "columns": [{"name", "label"}, ...], "rows": [[&lt;node&gt;, ...], ...],
 *   "rowHrefs": ["/todos/123", null, ...], "extraNode": &lt;node&gt;|null,
 *   "availableActions", "collectionPath",                                     // viewType "collection"
 *   "formMethod", "formAction", "fields": [...], "generalErrors": [...],       // viewType "form"
 *   "location": "...",                                                        // viewType "redirect"
 *   "errorTitle": "...", "errorNode": &lt;node&gt;              // viewType "error"
 * }
 * </pre>
 * Every node has the uniform shape RenderTreeBuilder produces -
 * {@code {"type", "label", "value", "children", "isHref"}} - for templates/html-ui/value.ftlh's
 * one recursive macro to walk generically, regardless of which resource it came from. "fields"
 * (viewType "form") has FormModelBuilder's own recursive shape instead - see its own Javadoc -
 * walked by form.ftlh's own recursive macro.
 * <p>
 * Full CRUD extension (the full-CRUD-HTML-UI design): the write methods (POST/PUT/PATCH/
 * DELETE) now produce two more outcomes on top of the original read-only ones - a 2xx becomes
 * "redirect" (HtmlRenderingProcessor turns this into an HX-Redirect response, never an actual
 * rendered page), and a 4xx *on an operation with a requestBody* re-renders the same form with
 * whatever was submitted plus inline errors, instead of the generic error page. "GET .../new"/
 * ".../{id}/edit" (tagged with the synthetic "x-dcentb-form" marker - see
 * RequestHandlerProvider#withCrudFormPathsAndActions) render that same "form" viewType from
 * scratch (blank, or pre-filled from the current item).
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
        String method = rawModel.get("method", JsonValue.NULL).getString();
        JsonValue formTargetMethod = rawModel.get(JsonArray.of("operation", "x-dcentb-form"));
        JsonValue requestBodySchema = rawModel.get(JsonArray.of("operation", "requestBody", "content", "application/json", "schema"));

        if (formTargetMethod != null && !formTargetMethod.isNull() && status == 200) {
            return formPageModel(rawModel, requestBodySchema, componentSchemas, response.get("body"), requestHeaders, isHtmx, formTargetMethod.getString());
        }
        if (isMutatingMethod(method) && status >= 200 && status < 300) {
            return redirectModel(rawModel, method, response, isHtmx);
        }
        if (isMutatingMethod(method) && status >= 400 && status < 500 && requestBodySchema != null) {
            return formReRenderModel(rawModel, requestBodySchema, componentSchemas, request, response, requestHeaders, isHtmx);
        }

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
            return collectionModel(rawModel, itemsValue.getJsonArray(), bodyObject, schema, componentSchemas, requestHeaders, isHtmx, pageTitle);
        }

        JsonObject rootNode = RenderTreeBuilder.buildNode(body, schema, null, componentSchemas, requestHeaders);
        String selfHref = bodyObject == null ? null : bodyObject.get(JsonArray.of("meta", "href"), JsonValue.NULL).getString();
        return JsonObject.EMPTY.put("viewType", "item").put("isHtmx", isHtmx).put("pageTitle", pageTitle).put("root", rootNode)
                .put("availableActions", availableActionsFor(rawModel))
                .put("selfHref", selfHref == null ? JsonValue.NULL : JsonValue.of(selfHref));
    }

    /**
     * The coarse "should an Add/Edit/Delete affordance even be offered" check shown on the
     * collection/item views - structural existence (does the collection even declare that
     * write method - "x-dcentb.collections.&lt;name&gt;.availableActions", baked in by
     * {@code RequestHandlerProvider#withCrudFormPathsAndActions}) *and* the same coarse,
     * best-effort permission check the dashboard and the form handlers themselves already use
     * ({@link CollectionVisibility}) - a caller who can't even see this collection on the
     * dashboard shouldn't see Edit/Delete buttons for it either, even though clicking one
     * through would just 403 harmlessly either way.
     */
    private static JsonObject availableActionsFor(JsonObject rawModel) {
        String collectionName = CollectionNameProvider.getCollectionName(rawModel);
        JsonObject collectionConfig = rawModel.get(JsonArray.of("x-dcentb", "collections", collectionName), JsonObject.EMPTY).getJsonObject();
        JsonObject structural = collectionConfig.get("availableActions", JsonObject.EMPTY).getJsonObject();

        JsonValue authenticatedUser = rawModel.get("authenticatedUser");
        JsonArray callerPermissions = authenticatedUser == null ? null : authenticatedUser.get("permissions", JsonArray.EMPTY).getJsonArray();
        boolean visible = CollectionVisibility.isVisibleTo(callerPermissions, collectionConfig);

        return JsonObject.EMPTY
                .put("create", visible && structural.get("create", JsonValue.FALSE).getBoolean())
                .put("edit", visible && structural.get("edit", JsonValue.FALSE).getBoolean())
                .put("delete", visible && structural.get("delete", JsonValue.FALSE).getBoolean());
    }

    private static boolean isMutatingMethod(String method) {
        return "post".equals(method) || "put".equals(method) || "patch".equals(method) || "delete".equals(method);
    }

    /** "GET .../new" (blank) or "GET .../{id}/edit" (pre-filled from the just-read current item). */
    private static JsonObject formPageModel(JsonObject rawModel, JsonValue requestBodySchema, JsonObject componentSchemas,
                                             JsonValue currentValue, JsonObject requestHeaders, boolean isHtmx, String formMethod) {
        String pageTitle = rawModel.get(JsonArray.of("operation", "summary"), JsonValue.of("Form")).getString();
        JsonObject formModel = FormModelBuilder.build(requestBodySchema, componentSchemas, currentValue, null, requestHeaders);
        return JsonObject.EMPTY
                .put("viewType", "form")
                .put("isHtmx", isHtmx)
                .put("pageTitle", pageTitle)
                .put("formMethod", formMethod)
                .put("formAction", formActionFor(rawModel))
                .put("fields", formModel.get("fields"))
                .put("generalErrors", formModel.get("generalErrors"));
    }

    /** A failed POST/PUT/PATCH re-renders the same form - pre-filled from what was actually submitted, with inline errors. */
    private static JsonObject formReRenderModel(JsonObject rawModel, JsonValue requestBodySchema, JsonObject componentSchemas,
                                                 JsonObject request, JsonObject response, JsonObject requestHeaders, boolean isHtmx) {
        String pageTitle = rawModel.get(JsonArray.of("operation", "summary"), JsonValue.of("Form")).getString();
        JsonValue submittedValue = request.get("body");
        JsonObject errorsEnvelope = response.get("body", JsonObject.EMPTY).getJsonObject();
        JsonObject formModel = FormModelBuilder.build(requestBodySchema, componentSchemas, submittedValue, errorsEnvelope, requestHeaders);
        String method = rawModel.get("method", JsonValue.NULL).getString();
        String action = QueryString.pathOf(request.get("uri", JsonValue.NULL).getString());
        return JsonObject.EMPTY
                .put("viewType", "form")
                .put("isHtmx", isHtmx)
                .put("pageTitle", pageTitle)
                .put("formMethod", method)
                .put("formAction", action)
                .put("fields", formModel.get("fields"))
                .put("generalErrors", formModel.get("generalErrors"));
    }

    /** The real submission target: the actual incoming request's own URI (so "{id}" is a real value), minus the synthetic "/new"/"/edit" suffix. */
    private static String formActionFor(JsonObject rawModel) {
        JsonObject request = rawModel.get("request", JsonObject.EMPTY).getJsonObject();
        String path = QueryString.pathOf(request.get("uri", JsonValue.NULL).getString());
        if (path.endsWith("/edit")) {
            return path.substring(0, path.length() - "/edit".length());
        }
        if (path.endsWith("/new")) {
            return path.substring(0, path.length() - "/new".length());
        }
        return path;
    }

    /**
     * A successful write never renders a page - HtmlRenderingProcessor turns this "redirect"
     * viewType into an HX-Redirect response instead (htmx would otherwise try to swap a real
     * 3xx's target in as a fragment - see the full-CRUD-HTML-UI design, section 6). DELETE has
     * no body to read a "meta.href" from, so its destination is the collection path itself -
     * the operation's own declared path with its trailing "{id}" segment stripped.
     */
    private static JsonObject redirectModel(JsonObject rawModel, String method, JsonObject response, boolean isHtmx) {
        String location;
        if ("delete".equals(method)) {
            location = collectionPathFor(rawModel);
        } else {
            JsonObject body = response.get("body", JsonObject.EMPTY).getJsonObject();
            location = body.get(JsonArray.of("meta", "href"), JsonValue.NULL).getString();
            if (location == null) {
                location = collectionPathFor(rawModel);
            }
        }
        return JsonObject.EMPTY.put("viewType", "redirect").put("isHtmx", isHtmx).put("location", location);
    }

    private static String collectionPathFor(JsonObject rawModel) {
        String path = rawModel.get("path", JsonValue.of("/")).getString();
        return path.replaceFirst("/\\{[^}]+}$", "");
    }

    private static JsonObject errorModel(boolean isHtmx, String errorTitle, String errorMessage) {
        JsonObject messageNode = JsonObject.EMPTY.put("type", "scalar").put("isHref", false).put("value", errorMessage);
        return JsonObject.EMPTY.put("viewType", "error").put("isHtmx", isHtmx).put("pageTitle", errorTitle)
                .put("errorTitle", errorTitle).put("errorNode", messageNode);
    }

    private static JsonObject collectionModel(JsonObject rawModel, JsonArray items, JsonObject bodyObject, JsonValue collectionSchema, JsonObject componentSchemas,
                                                JsonObject requestHeaders, boolean isHtmx, String pageTitle) {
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

        // Every other top-level property of the response (next/best/contacts/... - any
        // "href"-shaped link, anywhere, is already rendered generically by RenderTreeBuilder)
        // rendered alongside the table - see the full-CRUD-HTML-UI design, section 7. No
        // client-side pagination heuristic any more: a collection with no such link in its own
        // response simply shows none, which is the correct, expected result, not a gap.
        // Deliberately *no* schema passed here (unlike every other buildNode call in this
        // file): these are exactly the properties the collection's own response schema never
        // declared - dcentb injects a top-level "meta.href" self-link onto every collection
        // response regardless of what the author's schema says - so resolving against
        // "x-ui.properties" would only ever see the schema's own declared names (here, just
        // "items") and silently render nothing. RenderTreeBuilder's schema-less fallback (the
        // body's own key order, raw keys as labels) is exactly what's needed for "whatever
        // extra thing the server actually put in the response."
        JsonObject siblingProperties = bodyObject.remove("items");
        JsonObject extraNode = siblingProperties.isEmpty() ? null
                : RenderTreeBuilder.buildNode(siblingProperties.jsonValue(), null, null, componentSchemas, requestHeaders);

        return JsonObject.EMPTY
                .put("viewType", "collection")
                .put("isHtmx", isHtmx)
                .put("pageTitle", pageTitle)
                .put("columns", columns)
                .put("rows", rows)
                .put("rowHrefs", rowHrefs)
                .put("extraNode", extraNode == null ? JsonValue.NULL : extraNode.jsonValue())
                .put("availableActions", availableActionsFor(rawModel))
                .put("collectionPath", collectionPathFor(rawModel));
    }

    /** "properties.items.items" - the array property named "items", then its own "items" (array-element) schema. */
    private static JsonValue itemSchemaOf(JsonValue collectionSchema, JsonObject componentSchemas) {
        JsonObject resolved = SchemaRef.resolve(collectionSchema, componentSchemas);
        return resolved == null ? null : resolved.get(JsonArray.of("properties", "items", "items"));
    }

    private static JsonValue responseSchemaFor(JsonObject rawModel, int status) {
        return rawModel.get(JsonArray.of("operation", "responses", String.valueOf(status), "content", "application/json", "schema"));
    }
}
