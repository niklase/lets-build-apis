package com.zuunr.dcentb.schema;

import com.zuunr.api.openapi.OpenApiDocumentValidator;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The fast feedback loop for editing a dcentb OpenAPI document - no Spring context, no
 * MongoDB connection. Run it as
 * {@code java -cp <dcentb-jar-with-dependencies> com.zuunr.dcentb.schema.ValidateDcentbSpecCli <path>}.
 * <p>
 * Two modes, chosen by where &lt;path&gt; sits:
 * <ul>
 *   <li>Inside a "collections/" directory: validated alone, against
 *       collection-file.schema.json, exactly as MultiFileOpenApiDocumentAssembler would before
 *       merging it - the tightest loop when editing just that one collection, regardless of
 *       whether a sibling collection file or the root document is currently broken.</li>
 *   <li>Anywhere else: treated as a root document - assembled with any sibling
 *       "collections/*.json" files (none found behaves exactly like a single-file document),
 *       then checked against both the official OAS 3.1 meta-schema and x-dcentb.schema.json.</li>
 * </ul>
 */
public final class ValidateDcentbSpecCli {

    private static final String COLLECTIONS_DIR_NAME = "collections";

    private ValidateDcentbSpecCli() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: ValidateDcentbSpecCli <path-to-openapi-file-or-collection-file>");
            System.exit(2);
        }
        Path path = Path.of(args[0]);
        try {
            if (isInsideCollectionsDirectory(path)) {
                validateSingleCollectionFile(path);
            } else {
                validateRootDocument(path);
            }
            System.out.println("OK: " + args[0]);
        } catch (IOException e) {
            System.err.println("Could not read " + args[0] + ": " + e.getMessage());
            System.exit(2);
        } catch (IllegalStateException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    private static boolean isInsideCollectionsDirectory(Path path) {
        Path parent = path.toAbsolutePath().getParent();
        return parent != null && COLLECTIONS_DIR_NAME.equals(parent.getFileName().toString());
    }

    private static void validateSingleCollectionFile(Path path) throws IOException {
        JsonObject collectionFileContent = JsonValueFactory.create(Files.readString(path)).getJsonObject();
        CollectionFileValidator.validate(path.getFileName().toString(), collectionFileContent);
    }

    private static void validateRootDocument(Path path) throws IOException {
        JsonObject openApiDocument = MultiFileOpenApiDocumentAssembler.assemble(new FileSystemResource(path));
        OpenApiDocumentValidator.validate(openApiDocument.jsonValue());
        XDcentbDocumentValidator.validate(openApiDocument);
    }
}
