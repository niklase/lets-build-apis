package com.zuunr.dcentb.schema;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers MultiFileOpenApiDocumentAssembler against real classpath resources (not an in-memory
 * ByteArrayResource) - the discovery logic branches specifically on ClassPathResource, so this
 * exercises the same resolution path a real "classpath:todo-api.openapi.json" deployment uses,
 * including the "collections/" directory sitting next to it on the classpath.
 */
class MultiFileOpenApiDocumentAssemblerTest {

    private static final String BASE = "com/zuunr/dcentb/schema/MultiFileOpenApiDocumentAssemblerTest/";

    private static Resource rootResource(String scenario) {
        return new ClassPathResource(BASE + scenario + "/root.json");
    }

    @Test
    @DisplayName("no 'collections/' directory next to the root file - document is returned unchanged")
    void noCollectionsDirectoryLeavesDocumentUnchanged() throws Exception {
        JsonObject document = MultiFileOpenApiDocumentAssembler.assemble(rootResource("no-collections-dir"));

        assertTrue(document.get("paths").getJsonObject().containsKey("/widgets"));
        assertTrue(document.get(JsonArray.of("x-dcentb", "collections")).getJsonObject().containsKey("widgets"));
        assertEquals(1, document.get("paths").getJsonObject().size());
        assertEquals(1, document.get(JsonArray.of("x-dcentb", "collections")).getJsonObject().size());
    }

    @Test
    @DisplayName("every 'collections/<name>.json' file is merged: its paths, and its 'collection' under x-dcentb.collections.<name>")
    void collectionFilesAreMergedByFilenameAsCollectionName() throws Exception {
        JsonObject document = MultiFileOpenApiDocumentAssembler.assemble(rootResource("with-collections"));

        JsonObject paths = document.get("paths").getJsonObject();
        assertTrue(paths.containsKey("/todos"));
        assertTrue(paths.containsKey("/teachers"));

        JsonObject collections = document.get(JsonArray.of("x-dcentb", "collections")).getJsonObject();
        assertTrue(collections.get("todos").getJsonObject().get("permissions").getJsonObject().containsKey("user"));
        assertTrue(collections.get("teachers").getJsonObject().get("permissions").getJsonObject().containsKey("admin"));
    }

    @Test
    @DisplayName("a path declared both in the root document and in a collection file fails fast")
    void duplicatePathFailsFast() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> MultiFileOpenApiDocumentAssembler.assemble(rootResource("collision-path")));
        assertTrue(exception.getMessage().contains("/todos"), exception.getMessage());
    }

    @Test
    @DisplayName("a collection declared both inline in x-dcentb.collections and as a collection file fails fast")
    void duplicateCollectionNameFailsFast() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> MultiFileOpenApiDocumentAssembler.assemble(rootResource("collision-collection")));
        assertTrue(exception.getMessage().contains("todos"), exception.getMessage());
    }

    @Test
    @DisplayName("an invalid collection file (e.g. a misspelled 'permissions' key) is rejected before merging")
    void invalidCollectionFileFailsFast() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> MultiFileOpenApiDocumentAssembler.assemble(rootResource("broken-collection-file")));
        assertTrue(exception.getMessage().contains("todos.json"), exception.getMessage());
        assertTrue(exception.getMessage().contains("permisions"), exception.getMessage());
    }
}
