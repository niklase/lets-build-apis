package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.DisplayNameResolver;
import com.zuunr.dcentb.rest.html.RenderTreeBuilder;
import com.zuunr.dcentb.rest.html.SchemaRef;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the recursive form field-tree for create/edit forms from a request-body schema -
 * the form counterpart of {@link RenderTreeBuilder}, parallel to how
 * {@link HtmlViewModelBuilder} is the form counterpart of nothing (it's display-only) - see
 * html-ui-rendering-design.md's full-CRUD-HTML-UI extension, section 5 for the overall
 * design.
 * <p>
 * The field *set* is the request-body schema's own "properties" keys, never a response
 * schema's - filtered to drop anything "readOnly": true (checked on the property's own
 * declaration site, not after resolving a "$ref", since that's where an author marks a
 * shared field read-only for a specific usage). An object field whose children are *all*
 * filtered out this way is dropped entirely, not rendered as an empty, non-interactive
 * section. Order/labels reuse the exact same "x-ui.properties" convention
 * {@link RenderTreeBuilder} already uses for display.
 * <p>
 * Node shape - uniform whether it's a top-level field, a nested object's child, or a row
 * inside a nested array:
 * <pre>
 * scalar: {"kind":"scalar","name","label","widget","required","value"?,"checked"?,"options"?,"error"?}
 * object: {"kind":"object","label","fields":[...]}
 * array:  {"kind":"array","label","itemFields":[...],"itemTemplate":&lt;node&gt;}
 * </pre>
 * "name" on a scalar node is already the full bracket-path form field name (e.g.
 * "grades[0][subject]") - object/array nodes don't carry their own "name" since nothing
 * submits them directly, only their descendants do.
 */
public final class FormModelBuilder {

    private static final String REQUEST_BODY_POINTER_PREFIX = "/request/body";

    private FormModelBuilder() {
    }

    public static JsonObject build(JsonValue requestBodySchema, JsonObject componentSchemas,
                                    JsonValue currentValue, JsonObject errorsEnvelope, JsonObject requestHeaders) {
        Map<String, String> errorsByPath = new LinkedHashMap<>();
        List<String> unmappableErrorMessages = new ArrayList<>();
        if (errorsEnvelope != null) {
            for (JsonValue errorEntry : errorsEnvelope.get("errors", JsonArray.EMPTY).getJsonArray()) {
                JsonObject error = errorEntry.getJsonObject();
                String message = extractMessage(error);
                String bracketPath = bracketPathFromPointer(error.get("field", JsonValue.NULL).getString());
                if (bracketPath != null) {
                    errorsByPath.put(bracketPath, message);
                } else {
                    unmappableErrorMessages.add(message);
                }
            }
        }

        Set<String> consumed = new HashSet<>();
        JsonObject resolvedSchema = SchemaRef.resolve(requestBodySchema, componentSchemas);
        JsonArray fields = resolvedSchema == null ? JsonArray.EMPTY
                : buildObjectFields(resolvedSchema, currentValue, "", componentSchemas, errorsByPath, consumed, requestHeaders);

        JsonArray generalErrors = JsonArray.EMPTY;
        for (String message : unmappableErrorMessages) {
            generalErrors = generalErrors.add(JsonValue.of(message));
        }
        for (Map.Entry<String, String> entry : errorsByPath.entrySet()) {
            if (!consumed.contains(entry.getKey())) {
                generalErrors = generalErrors.add(JsonValue.of(entry.getValue()));
            }
        }

        return JsonObject.EMPTY.put("fields", fields).put("generalErrors", generalErrors);
    }

    private static JsonArray buildObjectFields(JsonObject objectSchema, JsonValue objectValue, String pathPrefix,
                                                 JsonObject componentSchemas, Map<String, String> errorsByPath,
                                                 Set<String> consumed, JsonObject requestHeaders) {
        JsonObject properties = objectSchema.get("properties", JsonObject.EMPTY).getJsonObject();
        JsonArray required = objectSchema.get("required", JsonArray.EMPTY).getJsonArray();
        JsonArray xUiProperties = objectSchema.get(JsonArray.of("x-ui", "properties"), JsonValue.NULL).getJsonArray();

        List<String> names = new ArrayList<>();
        if (xUiProperties != null) {
            for (JsonValue entry : xUiProperties) {
                names.add(entry.get("name").getString());
            }
        } else {
            names.addAll(properties.keySet());
        }

        JsonObject objectValueObject = objectValue == null ? null : objectValue.getJsonObject();

        JsonArray fields = JsonArray.EMPTY;
        for (String name : names) {
            JsonValue propertySchema = properties.get(name);
            if (propertySchema == null || isReadOnly(propertySchema)) {
                continue;
            }
            String bracketPath = pathPrefix.isEmpty() ? name : pathPrefix + "[" + name + "]";
            String label = DisplayNameResolver.resolve(requestHeaders, RenderTreeBuilder.displayNameOf(name, xUiProperties), name);
            boolean required_ = contains(required, name);
            JsonValue propertyValue = objectValueObject == null ? null : objectValueObject.get(name);

            JsonObject node = buildNode(propertySchema, propertyValue, bracketPath, label, required_,
                    componentSchemas, errorsByPath, consumed, requestHeaders);
            if (node != null) {
                fields = fields.add(node);
            }
        }
        return fields;
    }

    private static JsonObject buildNode(JsonValue schemaRaw, JsonValue value, String bracketPath, String label, boolean required,
                                         JsonObject componentSchemas, Map<String, String> errorsByPath,
                                         Set<String> consumed, JsonObject requestHeaders) {
        JsonObject resolvedSchema = SchemaRef.resolve(schemaRaw, componentSchemas);
        if (resolvedSchema == null) {
            return buildScalarNode(JsonObject.EMPTY, value, bracketPath, label, required, errorsByPath, consumed);
        }
        if (resolvedSchema.get("items") != null) {
            return buildArrayNode(resolvedSchema, value, label, componentSchemas, errorsByPath, consumed, requestHeaders, bracketPath);
        }
        if (resolvedSchema.get("properties") != null) {
            JsonArray childFields = buildObjectFields(resolvedSchema, value, bracketPath, componentSchemas, errorsByPath, consumed, requestHeaders);
            if (childFields.isEmpty()) {
                return null; // every child was readOnly (or there were none) - nothing useful to show
            }
            return JsonObject.EMPTY.put("kind", "object").put("label", label).put("fields", childFields);
        }
        return buildScalarNode(resolvedSchema, value, bracketPath, label, required, errorsByPath, consumed);
    }

    private static JsonObject buildArrayNode(JsonObject arraySchema, JsonValue value, String label,
                                              JsonObject componentSchemas, Map<String, String> errorsByPath,
                                              Set<String> consumed, JsonObject requestHeaders, String bracketPath) {
        JsonValue itemsSchema = arraySchema.get("items");
        JsonArray existing = value == null ? null : value.getJsonArray();

        JsonArray itemFields = JsonArray.EMPTY;
        if (existing != null) {
            int index = 0;
            for (JsonValue element : existing) {
                JsonObject rowNode = buildNode(itemsSchema, element, bracketPath + "[" + index + "]", null, false,
                        componentSchemas, errorsByPath, consumed, requestHeaders);
                if (rowNode != null) {
                    itemFields = itemFields.add(rowNode);
                }
                index++;
            }
        }

        // The template row never has a real value or a matching error - it's a blank clone
        // source for Add-row JS, with "__INDEX__" standing in for a real array index.
        JsonObject itemTemplate = buildNode(itemsSchema, null, bracketPath + "[__INDEX__]", null, false,
                componentSchemas, new LinkedHashMap<>(), new HashSet<>(), requestHeaders);
        if (itemTemplate == null) {
            itemTemplate = JsonObject.EMPTY.put("kind", "object").put("fields", JsonArray.EMPTY);
        }

        return JsonObject.EMPTY.put("kind", "array").put("label", label)
                .put("itemFields", itemFields)
                .put("itemTemplate", itemTemplate);
    }

    private static JsonObject buildScalarNode(JsonObject schema, JsonValue value, String bracketPath, String label,
                                               boolean required, Map<String, String> errorsByPath, Set<String> consumed) {
        String widget = inferWidget(schema);
        JsonObject node = JsonObject.EMPTY
                .put("kind", "scalar")
                .put("name", bracketPath)
                .put("label", label == null ? "" : label)
                .put("widget", widget)
                .put("required", required);

        if (value != null && !value.isNull()) {
            if ("checkbox".equals(widget)) {
                node = node.put("checked", value.isBoolean() && value.getBoolean());
            } else {
                node = node.put("value", scalarAsString(value));
            }
        }

        JsonValue enumValues = schema.get("enum");
        if (enumValues != null && enumValues.isJsonArray()) {
            node = node.put("options", enumValues);
        }

        String error = errorsByPath.get(bracketPath);
        if (error != null) {
            node = node.put("error", error);
            consumed.add(bracketPath);
        }
        return node;
    }

    private static String inferWidget(JsonObject schema) {
        JsonValue override = schema.get(JsonArray.of("x-ui", "widget"));
        if (override != null && override.isString()) {
            return override.getString();
        }
        if (schema.get("enum") != null) {
            return "select";
        }
        String type = schema.get("type", JsonValue.NULL).getString();
        String format = schema.get("format", JsonValue.NULL).getString();
        if ("boolean".equals(type)) {
            return "checkbox";
        }
        if ("integer".equals(type) || "number".equals(type)) {
            return "number";
        }
        if ("date-time".equals(format)) {
            return "datetime-local";
        }
        if ("date".equals(format)) {
            return "date";
        }
        return "text";
    }

    private static boolean isReadOnly(JsonValue propertySchemaRaw) {
        JsonObject schemaObject = propertySchemaRaw.getJsonObject();
        return schemaObject != null && schemaObject.get("readOnly", JsonValue.FALSE).getBoolean();
    }

    private static boolean contains(JsonArray array, String value) {
        for (JsonValue entry : array) {
            if (value.equals(entry.getString())) {
                return true;
            }
        }
        return false;
    }

    private static String scalarAsString(JsonValue value) {
        if (value.isString()) {
            return value.getString();
        }
        if (value.isBoolean()) {
            return value.getBoolean() ? "true" : "false";
        }
        return String.valueOf(value.getValue());
    }

    private static String extractMessage(JsonObject error) {
        for (JsonValue violation : error.get("violations", JsonArray.EMPTY).getJsonArray()) {
            if ("description".equals(violation.get("keyword", JsonValue.NULL).getString())) {
                return violation.get("value", JsonValue.NULL).getString();
            }
        }
        return "Invalid value";
    }

    /** "/request/body/grades/0/subject" -&gt; "grades[0][subject]"; anything outside "/request/body" maps to null (a general error, not field-level). */
    static String bracketPathFromPointer(String pointer) {
        if (pointer == null || !pointer.startsWith(REQUEST_BODY_POINTER_PREFIX)) {
            return null;
        }
        String remainder = pointer.substring(REQUEST_BODY_POINTER_PREFIX.length());
        if (remainder.isEmpty()) {
            return null; // the whole body, not a specific field
        }
        StringBuilder bracketPath = new StringBuilder();
        boolean first = true;
        for (String segment : remainder.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (first) {
                bracketPath.append(segment);
                first = false;
            } else {
                bracketPath.append("[").append(segment).append("]");
            }
        }
        return bracketPath.length() == 0 ? null : bracketPath.toString();
    }
}
