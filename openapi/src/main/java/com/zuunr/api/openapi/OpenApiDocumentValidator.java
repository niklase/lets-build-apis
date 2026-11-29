package com.zuunr.api.openapi;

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
 * Validates a whole OpenAPI document against the official OAS 3.1 meta-schema - see
 * schema/oas-3.1-schema.json for provenance. Deliberately NOT maintained by hand: that
 * resource is vendored verbatim from spec.openapis.org, and this class only loads and runs
 * it, the same way XDcentbDocumentValidator runs x-dcentb.schema.json. Catches unknown/
 * misspelled OAS-level keys (paths, operations, parameters, security schemes, ...) - it does
 * NOT validate the internals of a Schema Object (e.g. a "dbSchema" or request/response body
 * schema), since the vendored meta-schema accepts any object/boolean there by design (see its
 * own "description"). Validating "x-..." extensions (including "x-dcentb" itself) is likewise
 * out of scope here - the meta-schema permits any "x-" key unconditionally.
 */
public final class OpenApiDocumentValidator {

    private static final JsonSchemaValidator VALIDATOR = new JsonSchemaValidator();
    private static final JsonValue SCHEMA = loadSchema();

    private OpenApiDocumentValidator() {
    }

    /**
     * @throws IllegalStateException if the document doesn't conform to the OAS 3.1 meta-schema -
     *                                the message lists every violation with its JSON pointer location.
     */
    public static void validate(JsonValue openApiDocument) {
        JsonObject result = VALIDATOR.validate(openApiDocument, SCHEMA, OutputStructure.DETAILED);
        if (result.get("valid", JsonValue.FALSE).getBoolean()) {
            return;
        }
        JsonValue errors = ApiErrorCreator.ERROR_ARRAY_WITH_VIOLATIONS_ARRAY.createErrors(result, openApiDocument, SCHEMA.as(JsonSchema.class));
        throw new IllegalStateException("Invalid OpenAPI document - " + errors.getJsonArray().size() + " problem(s):\n"
                + JsonSchemaErrorFormatter.format(errors, ""));
    }

    private static JsonValue loadSchema() {
        try (InputStream in = OpenApiDocumentValidator.class.getResourceAsStream("schema/oas-3.1-schema.json")) {
            if (in == null) {
                throw new IllegalStateException("schema/oas-3.1-schema.json not found on classpath next to " + OpenApiDocumentValidator.class.getName());
            }
            return JsonValueFactory.create(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
