package com.zuunr.dcentb.rest.util;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.schema.JsonSchema;
import com.zuunr.json.schema.validation.JsonSchemaValidator;
import com.zuunr.json.schema.validation.OutputStructure;
import com.zuunr.json.util.ApiErrorCreator;

/**
 * Builds every client-facing dcentb error response the same way: a schema is validated
 * against the real request/requestContext (or, when no real field is at fault, a small
 * instance built just to carry a deliberate violation), and the DETAILED validation result
 * is turned into a response body via {@link ApiErrorCreator#ERROR_ARRAY_WITH_VIOLATIONS_ARRAY}
 * - the same mechanism StateTransitionValidator and PreOperationAccessController already use.
 * This keeps every 4xx body shaped identically: {"errors": [{field, rejectedValue, violations}]}.
 */
public final class ApiErrorResponses {

    private static final JsonSchemaValidator VALIDATOR = new JsonSchemaValidator();

    private ApiErrorResponses() {
    }

    /**
     * A schema requiring {@code field} to be present at {@code pathToParent}, e.g.
     * pathToParent=["request","headers"], field="api-key" requires requestContext to have
     * request.headers["api-key"]. pathToParent=JsonArray.EMPTY requires it at the root of
     * whatever instance is validated.
     */
    public static JsonSchema requiredField(JsonArray pathToParent, String field, String description) {
        JsonArray parentPath = propertiesPath(pathToParent);
        return JsonObject.EMPTY
                .put(parentPath.add("required"), JsonArray.of(field))
                .put(parentPath.add("description"), description)
                .as(JsonSchema.class);
    }

    /**
     * A schema that deliberately fails for {@code field} at {@code pathToParent} (forces a
     * "const" mismatch against {@code expected}) - for failures that aren't themselves
     * expressible as a JSON Schema constraint (e.g. "this JWT's signature didn't verify"),
     * the same trick StateTransitionValidator already uses.
     */
    public static JsonSchema constFail(JsonArray pathToParent, String field, JsonValue expected, String description) {
        JsonArray fieldPath = propertiesPath(pathToParent).add("properties").add(field);
        return JsonObject.EMPTY
                .put(fieldPath.add("const"), expected)
                .put(fieldPath.add("description"), description)
                .as(JsonSchema.class);
    }

    /**
     * A schema requiring {@code field} at {@code pathToParent} to be of {@code expectedType} -
     * a genuine (non-forced) violation, e.g. "currentState" being null where an object is
     * expected because the resource doesn't exist.
     */
    public static JsonSchema typeFail(JsonArray pathToParent, String field, String expectedType, String description) {
        JsonArray fieldPath = propertiesPath(pathToParent).add("properties").add(field);
        return JsonObject.EMPTY
                .put(fieldPath.add("type"), expectedType)
                .put(fieldPath.add("description"), description)
                .as(JsonSchema.class);
    }

    public static JsonObject respond(int status, JsonValue instance, JsonSchema schema) {
        JsonObject result = VALIDATOR.validate(instance, schema, OutputStructure.DETAILED);
        JsonArray errors = ApiErrorCreator.ERROR_ARRAY_WITH_VIOLATIONS_ARRAY.createErrors(result, instance, schema).getJsonArray();
        return JsonObject.EMPTY.put("status", status).put("body", JsonObject.EMPTY.put("errors", errors));
    }

    /**
     * Interleaves "properties" before each real path segment, e.g. ["request","headers"]
     * becomes ["properties","request","properties","headers"] - the JSON Schema nesting
     * "properties" requires between each level.
     */
    private static JsonArray propertiesPath(JsonArray pathToParent) {
        JsonArray path = JsonArray.EMPTY;
        for (int i = 0; i < pathToParent.size(); i++) {
            path = path.add("properties").add(pathToParent.get(i));
        }
        return path;
    }
}
