package com.zuunr.api.openapi;

import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers OpenApiDocumentValidator against the vendored OAS 3.1 meta-schema (schema/
 * oas-3.1-schema.json) - including both real dcentb demo OpenAPI documents, run directly
 * against the checked-in spec files, with no Spring context and no MongoDB.
 */
class OpenApiDocumentValidatorTest {

    @Test
    @DisplayName("a minimal, correctly-shaped OpenAPI document is valid")
    void minimalValidDocumentPasses() {
        JsonValue doc = JsonValueFactory.create("""
                {
                  "openapi": "3.1.0",
                  "info": { "title": "Test", "version": "1.0.0" },
                  "paths": {}
                }
                """);

        assertDoesNotThrow(() -> OpenApiDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("KNOWN LIMITATION: an unknown top-level OAS key is NOT rejected")
    void unknownTopLevelKeyIsCurrentlyNotRejected() {
        // The vendored, unmodified OAS meta-schema expresses "no unknown keys" exclusively via
        // "unevaluatedProperties" (see its own "$ref" + "unevaluatedProperties: false" pattern,
        // used at every object-shaped $def, not just the root). com.zuunr.json 0.2.0's validator
        // does not implement the OBJECT form of that keyword (only "unevaluatedItems", for
        // arrays - see Keywords.java/JsonSchemaKeywordsOrderer.java). An unrecognized keyword is
        // inert per JSON Schema, so this silently validates. We deliberately did NOT hand-patch
        // the vendored schema to use "additionalProperties" instead - that would be exactly the
        // "maintain our own copy of the standard" this validator exists to avoid. This test pins
        // the current, known gap down: required/type/enum/pattern/format checks (see the other
        // tests here, and the real info.version bug this validator did catch) still work; typo'd
        // property names at any OAS object level currently do not get caught this way.
        JsonValue doc = JsonValueFactory.create("""
                {
                  "openapi": "3.1.0",
                  "info": { "title": "Test", "version": "1.0.0" },
                  "paths": {},
                  "pathss": {}
                }
                """);

        assertDoesNotThrow(() -> OpenApiDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("a missing top-level 'info' is rejected with the actual missing-key list, not just the schema's own self-description")
    void missingInfoObjectEntirelyIsRejectedWithUsefulMessage() {
        // Regression test for a real bug this validator's own error formatting had: when the
        // failing keyword is at the schema's own root (here, the top-level "required"),
        // ApiErrorCreator's "nearest ancestor description" fallback picks up the OAS
        // meta-schema's own self-description ("...without Schema Object validation") instead
        // of anything about this specific failure - see JsonSchemaErrorFormatter's Javadoc.
        JsonValue doc = JsonValueFactory.create("""
                {
                  "openapi": "3.1.0",
                  "paths": {}
                }
                """);

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> OpenApiDocumentValidator.validate(doc));
        assertTrue(exception.getMessage().contains("\"info\""), "message should name the actual missing key: " + exception.getMessage());
    }

    @Test
    @DisplayName("a missing required field (info.version) is still rejected - this is what caught the real students-demo bug")
    void missingRequiredFieldIsRejected() {
        JsonValue doc = JsonValueFactory.create("""
                {
                  "openapi": "3.1.0",
                  "info": { "title": "Test" },
                  "paths": {}
                }
                """);

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> OpenApiDocumentValidator.validate(doc));
        assertTrue(exception.getMessage().contains("info"), "message should point at the offending location: " + exception.getMessage());
    }

    @Test
    @DisplayName("an 'x-' prefixed extension key is always allowed, whatever its shape")
    void xExtensionKeysAreAlwaysAllowed() {
        JsonValue doc = JsonValueFactory.create("""
                {
                  "openapi": "3.1.0",
                  "info": { "title": "Test", "version": "1.0.0" },
                  "paths": {},
                  "x-anything": { "whatever": ["shape", 1, true] }
                }
                """);

        assertDoesNotThrow(() -> OpenApiDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("the real todo-demo spec, as checked in, is a valid OpenAPI document")
    void todoDemoSpecIsValid() throws IOException {
        assertDoesNotThrow(() -> OpenApiDocumentValidator.validate(loadDemoSpec("../dcentb-todo-demo/src/main/resources/todo-api.openapi.json")));
    }

    @Test
    @DisplayName("the real students-demo spec, as checked in, is a valid OpenAPI document")
    void studentsDemoSpecIsValid() throws IOException {
        assertDoesNotThrow(() -> OpenApiDocumentValidator.validate(loadDemoSpec("../dcentb-students-demo/src/main/resources/students-demo.openapi.json")));
    }

    private static JsonValue loadDemoSpec(String relativePath) throws IOException {
        return JsonValueFactory.create(Files.readString(Path.of(relativePath)));
    }
}
