package com.zuunr.dcentb.schema;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Reads the root OpenAPI document, then merges in every "collections/&lt;name&gt;.json" file
 * found next to it (none found - the common case today - leaves the document exactly as a
 * single-file deployment would read it; this is purely additive). Each collection file is
 * {@code {"paths": {...}, "collection": {...}}} - its "paths" entries are merged into the root
 * document's own "paths", and its "collection" object becomes
 * "x-dcentb.collections.&lt;name&gt;", where &lt;name&gt; is the file's own name (minus
 * ".json") - the same "name things by collection name" convention
 * "decoratorBasePackage + '.collections.' + name" already uses for ItemDecorator/TaskProcessor
 * classes. A path or collection name declared both inline in the root document and in a
 * collection file fails fast, rather than silently letting one shadow the other.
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

    private MultiFileOpenApiDocumentAssembler() {
    }

    public static JsonObject assemble(Resource rootResource) throws IOException {
        JsonObject document = readJson(rootResource);
        for (Resource collectionFileResource : discoverCollectionFiles(rootResource)) {
            document = mergeCollectionFile(document, collectionFileResource);
        }
        return document;
    }

    private static JsonObject mergeCollectionFile(JsonObject document, Resource collectionFileResource) throws IOException {
        String fileName = collectionFileResource.getFilename();
        String collectionName = fileName.substring(0, fileName.length() - JSON_SUFFIX.length());
        JsonObject collectionFileContent = readJson(collectionFileResource);
        CollectionFileValidator.validate(fileName, collectionFileContent);

        JsonObject existingCollections = document.get(JsonArray.of("x-dcentb", "collections"), JsonObject.EMPTY).getJsonObject();
        if (existingCollections.containsKey(collectionName)) {
            throw new IllegalStateException("Collection \"" + collectionName + "\" is declared both inline in the root "
                    + "document's \"x-dcentb.collections\" and in \"collections/" + fileName + "\" - remove one.");
        }

        JsonObject existingPaths = document.get("paths", JsonObject.EMPTY).getJsonObject();
        JsonObject newPaths = collectionFileContent.get("paths", JsonObject.EMPTY).getJsonObject();
        for (String path : newPaths.keySet()) {
            if (existingPaths.containsKey(path)) {
                throw new IllegalStateException("Path \"" + path + "\" from \"collections/" + fileName
                        + "\" is already declared elsewhere in the document - remove the duplicate.");
            }
            existingPaths = existingPaths.put(path, newPaths.get(path));
        }

        return document
                .put("paths", existingPaths.jsonValue())
                .put(JsonArray.of("x-dcentb", "collections", collectionName), collectionFileContent.get("collection"));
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
