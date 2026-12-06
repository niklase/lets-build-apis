package com.zuunr.dcentb.schema;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads the root OpenAPI document, then merges in every file found in its sibling
 * "collections/" directory (none found - the common case today - leaves the document
 * exactly as a single-file deployment would read it; this is purely additive). A
 * collection file is itself a genuine (partial) OpenAPI document - see
 * collection-file.schema.json - and may declare any number of "paths", any number of
 * "components.schemas" entries, and any number of "x-dcentb.collections.&lt;name&gt;" blocks;
 * there is no required 1:1 mapping between a file and a single collection (see AGENTS.md
 * for the recommended, but not enforced, convention).
 * <p>
 * All three merge targets - "paths", "components.schemas", "x-dcentb.collections" - follow
 * the same rule: every entry across the root document and every collection file is unioned
 * together, and a key that would end up with more than one real definition fails fast
 * rather than letting one silently shadow another. A "components.schemas" entry may instead
 * be a stub - {@code {"x-dcentb-defined-elsewhere": true}} - when a file references a schema
 * it doesn't own, purely so that file's own "$ref"s resolve when opened standalone in
 * generic OpenAPI tooling; a stub is never merged, and a name stubbed anywhere but never
 * actually, really defined anywhere also fails fast (a dangling reference).
 * <p>
 * Each collection file is validated in isolation, against collection-file.schema.json, before
 * merging - the fastest possible feedback when editing just one collection, independent of
 * whether a sibling collection file is currently broken. The merged result still goes through
 * the usual OpenApiDocumentValidator/XDcentbDocumentValidator checks afterwards, same as a
 * single-file document.
 */
public final class MultiFileOpenApiDocumentAssembler {

    private static final String COLLECTIONS_DIR = "collections";
    private static final String JSON_SUFFIX = ".json";
    private static final String PLACEHOLDER_FLAG = "x-dcentb-defined-elsewhere";
    private static final JsonArray SCHEMAS_PATH = JsonArray.of("components", "schemas");
    private static final JsonArray COLLECTIONS_PATH = JsonArray.of("x-dcentb", "collections");

    private MultiFileOpenApiDocumentAssembler() {
    }

    public static JsonObject assemble(Resource rootResource) throws IOException {
        JsonObject document = readJson(rootResource);

        Set<String> realSchemaNames = new HashSet<>(document.get(SCHEMAS_PATH, JsonObject.EMPTY).getJsonObject().keySet());
        Set<String> realCollectionNames = new HashSet<>(document.get(COLLECTIONS_PATH, JsonObject.EMPTY).getJsonObject().keySet());
        Set<String> placeholderReferencedSchemaNames = new HashSet<>();

        for (Resource collectionFileResource : discoverCollectionFiles(rootResource)) {
            String fileName = collectionFileResource.getFilename();
            JsonObject content = readJson(collectionFileResource);
            CollectionFileValidator.validate(fileName, content);

            document = mergePaths(document, content, fileName);
            document = mergeSchemas(document, content, fileName, realSchemaNames, placeholderReferencedSchemaNames);
            document = mergeCollections(document, content, fileName, realCollectionNames);
        }

        for (String name : placeholderReferencedSchemaNames) {
            if (!realSchemaNames.contains(name)) {
                throw new IllegalStateException("Schema \"" + name + "\" is referenced via \"" + PLACEHOLDER_FLAG
                        + "\" but is never actually defined anywhere (root document or any collection file) - "
                        + "fix the name, or add the real definition.");
            }
        }

        return document;
    }

    private static JsonObject mergePaths(JsonObject document, JsonObject content, String fileName) {
        JsonObject existingPaths = document.get("paths", JsonObject.EMPTY).getJsonObject();
        JsonObject newPaths = content.get("paths", JsonObject.EMPTY).getJsonObject();
        for (String path : newPaths.keySet()) {
            if (existingPaths.containsKey(path)) {
                throw new IllegalStateException("Path \"" + path + "\" from \"collections/" + fileName
                        + "\" is already declared elsewhere in the document - remove the duplicate.");
            }
            existingPaths = existingPaths.put(path, newPaths.get(path));
        }
        return document.put("paths", existingPaths.jsonValue());
    }

    private static JsonObject mergeSchemas(JsonObject document, JsonObject content, String fileName,
                                            Set<String> realSchemaNames, Set<String> placeholderReferencedSchemaNames) {
        JsonObject newSchemas = content.get(SCHEMAS_PATH, JsonObject.EMPTY).getJsonObject();
        JsonObject existingSchemas = document.get(SCHEMAS_PATH, JsonObject.EMPTY).getJsonObject();
        for (String name : newSchemas.keySet()) {
            JsonValue schemaValue = newSchemas.get(name);
            if (isPlaceholder(schemaValue)) {
                placeholderReferencedSchemaNames.add(name);
                continue; // stubs are never merged - the real definition lives wherever it's declared for real
            }
            if (!realSchemaNames.add(name)) {
                throw new IllegalStateException("Schema \"" + name + "\" from \"collections/" + fileName
                        + "\" is already defined elsewhere (root document or another collection file) - remove the duplicate.");
            }
            existingSchemas = existingSchemas.put(name, schemaValue);
        }
        return document.put(SCHEMAS_PATH, existingSchemas.jsonValue());
    }

    private static boolean isPlaceholder(JsonValue schemaValue) {
        JsonObject schemaObject = schemaValue.getJsonObject();
        if (schemaObject == null) {
            return false; // a bare boolean schema (true/false) is a real (trivial) schema, never a stub
        }
        JsonValue flag = schemaObject.get(PLACEHOLDER_FLAG);
        return flag != null && flag.isBoolean() && Boolean.TRUE.equals(flag.getBoolean());
    }

    private static JsonObject mergeCollections(JsonObject document, JsonObject content, String fileName, Set<String> realCollectionNames) {
        JsonObject newCollections = content.get(COLLECTIONS_PATH, JsonObject.EMPTY).getJsonObject();
        JsonObject existingCollections = document.get(COLLECTIONS_PATH, JsonObject.EMPTY).getJsonObject();
        for (String name : newCollections.keySet()) {
            if (!realCollectionNames.add(name)) {
                throw new IllegalStateException("Collection \"" + name + "\" from \"collections/" + fileName
                        + "\" is already declared elsewhere (root document or another collection file) - remove the duplicate.");
            }
            existingCollections = existingCollections.put(name, newCollections.get(name));
        }
        return document.put(COLLECTIONS_PATH, existingCollections.jsonValue());
    }

    /**
     * Scheme-agnostic: works the same whether "dcentb.openapi.file" is a "classpath:" or
     * "file:" resource (the only two forms any existing deployment uses). A missing
     * "collections/" directory - the default, single-file case - yields an empty array
     * rather than an error; that's the whole point of this being purely additive.
     */
    private static Resource[] discoverCollectionFiles(Resource rootResource) throws IOException {
        String pattern;
        if (rootResource instanceof ClassPathResource classPathResource) {
            String path = classPathResource.getPath();
            int lastSlash = path.lastIndexOf('/');
            String baseDir = lastSlash >= 0 ? path.substring(0, lastSlash + 1) : "";
            pattern = "classpath*:" + baseDir + COLLECTIONS_DIR + "/*" + JSON_SUFFIX;
        } else {
            // Some Resource implementations (e.g. ByteArrayResource, used by tests that hand
            // dcentb an in-memory document) have no "sibling location" at all - that's not a
            // missing "collections/" directory, it's a resource type this feature doesn't
            // apply to, so treat it the same as "nothing found" rather than failing startup.
            Resource collectionsDirResource;
            try {
                collectionsDirResource = rootResource.createRelative(COLLECTIONS_DIR + "/");
            } catch (IOException e) {
                return new Resource[0];
            }
            String base = collectionsDirResource.getURL().toExternalForm();
            pattern = (base.endsWith("/") ? base : base + "/") + "*" + JSON_SUFFIX;
        }

        Resource[] resources = new PathMatchingResourcePatternResolver().getResources(pattern);
        Resource[] sorted = Arrays.copyOf(resources, resources.length);
        Arrays.sort(sorted, Comparator.comparing(Resource::getFilename));
        return sorted;
    }

    private static JsonObject readJson(Resource resource) throws IOException {
        return JsonValueFactory.create(new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).getJsonObject();
    }
}
