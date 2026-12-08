package com.zuunr.dcentb.schema;

import com.zuunr.json.JsonObject;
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
 * Covers XDcentbDocumentValidator against both hand-crafted fixtures and the two real demo
 * OpenAPI documents (dcentb-todo-demo, dcentb-students-demo) - run directly against the
 * checked-in spec files, with no Spring context and no MongoDB, so this is the "fast
 * feedback" loop itself under test, not just the validator's plumbing.
 */
class XDcentbDocumentValidatorTest {

    @Test
    @DisplayName("a minimal, correctly-shaped x-dcentb document is valid")
    void minimalValidDocumentPasses() {
        JsonObject doc = JsonValueFactory.create("""
                {
                  "x-dcentb": {
                    "collections": {
                      "todos": {
                        "dbSchema": true,
                        "permissions": {
                          "user": { "readItem": {}, "writeItem": {}, "readCollection": {} }
                        }
                      }
                    }
                  }
                }
                """).getJsonObject();

        assertDoesNotThrow(() -> XDcentbDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("a document with no x-dcentb at all is valid (treated as empty)")
    void missingXDcentbIsValid() {
        JsonObject doc = JsonObject.EMPTY.put("openapi", "3.1.0");
        assertDoesNotThrow(() -> XDcentbDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("an unknown top-level x-dcentb key is rejected")
    void unknownTopLevelKeyIsRejected() {
        JsonObject doc = JsonValueFactory.create("""
                {
                  "x-dcentb": {
                    "accessControl": { "apiKeys": { "demo-secret_alice_user": {} } }
                  }
                }
                """).getJsonObject();

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> XDcentbDocumentValidator.validate(doc));
        assertTrue(exception.getMessage().contains("apiKeys"), "message should point at the offending key: " + exception.getMessage());
    }

    @Test
    @DisplayName("queryItem and queryCollection are accepted permission keys")
    void queryItemAndQueryCollectionPermissionKeysAreAccepted() {
        JsonObject doc = JsonValueFactory.create("""
                {
                  "x-dcentb": {
                    "collections": {
                      "todos": {
                        "dbSchema": true,
                        "permissions": {
                          "user": { "readItem": {}, "writeItem": {}, "readCollection": {}, "queryItem": {}, "queryCollection": {} }
                        }
                      }
                    }
                  }
                }
                """).getJsonObject();

        assertDoesNotThrow(() -> XDcentbDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("a misspelled permission key (e.g. readItemSchema instead of readItem) is rejected")
    void misspelledPermissionKeyIsRejected() {
        JsonObject doc = JsonValueFactory.create("""
                {
                  "x-dcentb": {
                    "collections": {
                      "todos": {
                        "dbSchema": true,
                        "permissions": {
                          "user": { "readItemSchema": {} }
                        }
                      }
                    }
                  }
                }
                """).getJsonObject();

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> XDcentbDocumentValidator.validate(doc));
        assertTrue(exception.getMessage().contains("readItemSchema"), "message should point at the offending key: " + exception.getMessage());
    }

    @Test
    @DisplayName("a collection with no dbSchema at all is rejected (required)")
    void missingDbSchemaIsRejected() {
        JsonObject doc = JsonValueFactory.create("""
                {
                  "x-dcentb": {
                    "collections": {
                      "todos": {}
                    }
                  }
                }
                """).getJsonObject();

        assertThrows(IllegalStateException.class, () -> XDcentbDocumentValidator.validate(doc));
    }

    @Test
    @DisplayName("the real todo-demo spec, as checked in, is valid")
    void todoDemoSpecIsValid() throws IOException {
        assertDoesNotThrow(() -> XDcentbDocumentValidator.validate(loadDemoSpec("../dcentb-todo-demo/src/main/resources/todo-api.openapi.json")));
    }

    @Test
    @DisplayName("the real students-demo spec, as checked in, is valid")
    void studentsDemoSpecIsValid() throws IOException {
        assertDoesNotThrow(() -> XDcentbDocumentValidator.validate(loadDemoSpec("../dcentb-students-demo/src/main/resources/students-demo.openapi.json")));
    }

    private static JsonObject loadDemoSpec(String relativePath) throws IOException {
        return JsonValueFactory.create(Files.readString(Path.of(relativePath))).getJsonObject();
    }
}
