package com.zuunr.demo.todo;

import com.zuunr.dcentb.rest.controller.RequestHandlerProvider;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * "*IT.java" (not "*Test.java"): {@code RequestHandlerProvider}'s constructor provisions
 * API keys into MongoDB eagerly (see {@code ApiKeyProvisioner}), so booting it needs a real,
 * reachable MongoDB - this can't run as part of a plain "mvn test" and is picked up by
 * Failsafe on "mvn verify" instead, same convention as every other *IT.java in this project.
 * <p>
 * The demo spec is this feature's own live-verification vehicle (the full-CRUD-HTML-UI
 * design) - this confirms it still boots end to end: every "x-dcentb.collections.<name>"
 * block RequestHandlerProvider needs is present, the PATCH/DELETE operations added for the
 * CRUD UI are well-formed, and "subtasks" (the nested array-of-objects field exercising
 * inlines) resolves.
 */
class OpenApiSpecSmokeIT {

    /** Same default RequestHandlerProvider's Spring-wired constructor falls back to (its @Value default). */
    private static final String DEFAULT_MONGO_CONNECTION = "mongodb://admin:adminpassword@localhost:27017/?authSource=admin";

    @Test
    void todoDemoSpecBootsARequestHandlerProvider() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("todo-api.openapi.json")) {
            JsonObject document = JsonValueFactory.create(new String(in.readAllBytes())).getJsonObject();
            JsonObject mongoDbConfig = JsonObject.EMPTY.put("connection", DEFAULT_MONGO_CONNECTION);
            assertDoesNotThrow(() -> new RequestHandlerProvider(document, mongoDbConfig));
        }
    }
}
