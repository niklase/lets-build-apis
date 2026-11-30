package com.zuunr.dcentb.schema;

import com.zuunr.api.openapi.JsonSchemaErrorFormatter;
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
 * Validates one per-collection file (under a dcentb spec's "collections/" directory - see
 * MultiFileOpenApiDocumentAssembler) against collection-file.schema.json, in isolation from
 * every other collection file and before merging - the fastest possible feedback loop when
 * editing just one collection, independent of whether a sibling collection file is currently
 * broken or mid-edit.
 */
public final class CollectionFileValidator {

    private static final JsonSchemaValidator VALIDATOR = new JsonSchemaValidator();
    private static final JsonValue SCHEMA = loadSchema();

    private CollectionFileValidator() {
    }

    /**
     * @param fileName used only to name the file in the error message - this validator has no
     *                 opinion on naming conventions (that's MultiFileOpenApiDocumentAssembler's).
     * @throws IllegalStateException if the file doesn't conform to collection-file.schema.json.
     */
    public static void validate(String fileName, JsonObject collectionFileContent) {
        JsonObject result = VALIDATOR.validate(collectionFileContent.jsonValue(), SCHEMA, OutputStructure.DETAILED);
        if (result.get("valid", JsonValue.FALSE).getBoolean()) {
            return;
        }
        JsonValue errors = ApiErrorCreator.ERROR_ARRAY_WITH_VIOLATIONS_ARRAY.createErrors(result, collectionFileContent.jsonValue(), SCHEMA.as(JsonSchema.class));
        throw new IllegalStateException("Invalid collection file \"" + fileName + "\" - " + errors.getJsonArray().size() + " problem(s):\n"
                + JsonSchemaErrorFormatter.format(errors, ""));
    }

    private static JsonValue loadSchema() {
        try (InputStream in = CollectionFileValidator.class.getResourceAsStream("collection-file.schema.json")) {
            if (in == null) {
                throw new IllegalStateException("collection-file.schema.json not found on classpath next to " + CollectionFileValidator.class.getName());
            }
            return JsonValueFactory.create(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
