package com.zuunr.dcentb.schema;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import com.zuunr.json.schema.JsonSchema;
import com.zuunr.json.schema.validation.JsonSchemaValidator;
import com.zuunr.json.schema.validation.OutputStructure;
import com.zuunr.json.util.ApiErrorCreator;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * Validates the document-level "x-dcentb" extension against x-dcentb.schema.json (see that
 * resource for the extension's full shape), exactly as the author wrote it - before
 * RequestHandlerProvider merges in any externally-supplied deployment config
 * (mongodb.connection/db, auth0 secrets) or EffectiveOpenApiDoc/EffectiveXUi derive their own
 * defaults (dbCollection, collectionSchemas). Reuses the same JsonSchemaValidator +
 * ApiErrorCreator pipeline PreOperationAccessController/StateTransitionValidator already use
 * to turn a failed validation into readable, pointer-located messages - this is the same
 * machinery, just run once at startup against dcentb's own configuration extension instead of
 * at request time against a resource's declared schema.
 */
public final class XDcentbDocumentValidator {

    private static final JsonSchemaValidator VALIDATOR = new JsonSchemaValidator();
    private static final JsonValue SCHEMA = loadSchema();

    private XDcentbDocumentValidator() {
    }

    /**
     * @throws IllegalStateException if "x-dcentb" doesn't conform to x-dcentb.schema.json - the
     *                                message lists every violation with its JSON pointer location,
     *                                relative to "x-dcentb" itself.
     */
    public static void validate(JsonObject openApiDocument) {
        JsonValue xDcentb = openApiDocument.get("x-dcentb", JsonObject.EMPTY);
        JsonObject result = VALIDATOR.validate(xDcentb, SCHEMA, OutputStructure.DETAILED);
        if (result.get("valid", JsonValue.FALSE).getBoolean()) {
            return;
        }
        JsonValue errors = ApiErrorCreator.ERROR_ARRAY_WITH_VIOLATIONS_ARRAY.createErrors(result, xDcentb, SCHEMA.as(JsonSchema.class));
        throw new IllegalStateException("Invalid \"x-dcentb\" configuration - " + errors.getJsonArray().size() + " problem(s):\n" + format(errors));
    }

    private static String format(JsonValue errors) {
        StringBuilder message = new StringBuilder();
        for (JsonValue errorValue : errors.getJsonArray()) {
            JsonObject error = errorValue.getJsonObject();
            message.append("  at x-dcentb").append(error.get("field").getString()).append('\n');
            JsonArray violations = error.get("violations", JsonValue.NULL).getJsonArray();
            boolean anyReadable = appendReadableViolations(message, violations);
            if (!anyReadable) {
                // No schema "description" and no synthesized message (e.g. a plain "type"
                // mismatch) - fall back to naming the raw keyword that rejected the value.
                appendRawViolations(message, violations);
            }
        }
        return message.toString();
    }

    private static boolean appendReadableViolations(StringBuilder message, JsonArray violations) {
        boolean any = false;
        for (JsonValue violationValue : violations) {
            JsonValue value = violationValue.getJsonObject().get("value");
            if (value.isString()) {
                message.append("    ").append(value.getString()).append('\n');
                any = true;
            }
        }
        return any;
    }

    private static void appendRawViolations(StringBuilder message, JsonArray violations) {
        for (JsonValue violationValue : violations) {
            JsonObject violation = violationValue.getJsonObject();
            message.append("    keyword ").append(violation.get("keyword").getString())
                    .append(" = ").append(violation.get("value").toString()).append('\n');
        }
    }

    private static JsonValue loadSchema() {
        try (InputStream in = XDcentbDocumentValidator.class.getResourceAsStream("x-dcentb.schema.json")) {
            if (in == null) {
                throw new IllegalStateException("x-dcentb.schema.json not found on classpath next to " + XDcentbDocumentValidator.class.getName());
            }
            return JsonValueFactory.create(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
