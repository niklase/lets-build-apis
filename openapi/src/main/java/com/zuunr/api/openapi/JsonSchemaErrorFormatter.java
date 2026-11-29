package com.zuunr.api.openapi;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * Turns the output of {@code ApiErrorCreator.ERROR_ARRAY_WITH_VIOLATIONS_ARRAY.createErrors(...)}
 * (one entry per failing instance location, each with a "violations" array) into readable,
 * pointer-located text - the same shape of message for any JsonSchemaValidator-backed startup
 * check (an OpenAPI document against the OAS meta-schema, "x-dcentb" against its own schema, ...).
 * <p>
 * {@code ApiErrorCreator} picks up the nearest ancestor schema's own "description" as a
 * violation's human text. That's exactly right for a field-scoped schema (e.g. "x-dcentb"'s
 * "additionalProperties: false" + sibling "description"), but when the failing keyword is at
 * the schema's own root (e.g. a top-level "required"), the "nearest ancestor" IS the whole
 * document, so this can pick up the schema's own self-description instead of anything
 * specific to the failure. A boolean keywordValue (almost always "additionalProperties:
 * false"/"true") carries no information by itself, so it's skipped in favor of that
 * description text; any other keywordValue (e.g. "required"'s array of missing keys) is
 * genuinely informative and always shown, even alongside a possibly-too-generic description.
 */
public final class JsonSchemaErrorFormatter {

    private JsonSchemaErrorFormatter() {
    }

    public static String format(JsonValue errors, String locationPrefix) {
        StringBuilder message = new StringBuilder();
        for (JsonValue errorValue : errors.getJsonArray()) {
            JsonObject error = errorValue.getJsonObject();
            String field = error.get("field").getString();
            String location = field.isEmpty() ? (locationPrefix.isEmpty() ? "the document root" : locationPrefix) : locationPrefix + field;
            message.append("  at ").append(location).append('\n');
            appendViolations(message, error.get("violations", JsonValue.NULL).getJsonArray());
        }
        return message.toString();
    }

    private static void appendViolations(StringBuilder message, JsonArray violations) {
        boolean anyPrinted = false;
        for (JsonValue violationValue : violations) {
            if (appendViolationLine(message, violationValue.getJsonObject(), false)) {
                anyPrinted = true;
            }
        }
        if (!anyPrinted) {
            // Every candidate was a bare boolean keywordValue with no accompanying
            // description anywhere - still say something rather than an empty block.
            for (JsonValue violationValue : violations) {
                appendViolationLine(message, violationValue.getJsonObject(), true);
            }
        }
    }

    private static boolean appendViolationLine(StringBuilder message, JsonObject violation, boolean includeBareBooleans) {
        JsonValue value = violation.get("value");
        if (value.isString()) {
            message.append("    ").append(value.getString()).append('\n');
            return true;
        }
        if (value.isBoolean() && !includeBareBooleans) {
            return false;
        }
        message.append("    keyword ").append(violation.get("keyword").getString())
                .append(" = ").append(value.toString()).append('\n');
        return true;
    }
}
