package com.zuunr.dcentb.schema;

import com.zuunr.api.openapi.OpenApiDocumentValidator;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The fast feedback loop for editing a dcentb OpenAPI document: validates one file against
 * both the official OAS 3.1 meta-schema and x-dcentb.schema.json, then exits - no Spring
 * context, no MongoDB connection, no other collection's config needs to be correct first. Run
 * it as {@code java -cp <dcentb-jar-with-dependencies> com.zuunr.dcentb.schema.ValidateDcentbSpecCli <path-to-openapi-file>}.
 */
public final class ValidateDcentbSpecCli {

    private ValidateDcentbSpecCli() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: ValidateDcentbSpecCli <path-to-openapi-file>");
            System.exit(2);
        }
        try {
            String content = Files.readString(Path.of(args[0]));
            JsonObject openApiDocument = JsonValueFactory.create(content).getJsonObject();
            OpenApiDocumentValidator.validate(openApiDocument.jsonValue());
            XDcentbDocumentValidator.validate(openApiDocument);
            System.out.println("OK (OpenAPI shape + x-dcentb config): " + args[0]);
        } catch (IOException e) {
            System.err.println("Could not read " + args[0] + ": " + e.getMessage());
            System.exit(2);
        } catch (IllegalStateException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }
}
