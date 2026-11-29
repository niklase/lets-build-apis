package com.zuunr.dcentb.schema;

import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The fast feedback loop for editing an OpenAPI document's "x-dcentb" extension: validates one
 * file against x-dcentb.schema.json and exits - no Spring context, no MongoDB connection, no
 * other collection's config needs to be correct first. Run it as
 * {@code java -cp <dcentb-jar-with-dependencies> com.zuunr.dcentb.schema.ValidateXDcentbCli <path-to-openapi-file>}.
 */
public final class ValidateXDcentbCli {

    private ValidateXDcentbCli() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: ValidateXDcentbCli <path-to-openapi-file>");
            System.exit(2);
        }
        try {
            String content = Files.readString(Path.of(args[0]));
            JsonObject openApiDocument = JsonValueFactory.create(content).getJsonObject();
            XDcentbDocumentValidator.validate(openApiDocument);
            System.out.println("x-dcentb config OK: " + args[0]);
        } catch (IOException e) {
            System.err.println("Could not read " + args[0] + ": " + e.getMessage());
            System.exit(2);
        } catch (IllegalStateException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }
}
