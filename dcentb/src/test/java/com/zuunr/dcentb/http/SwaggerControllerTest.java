package com.zuunr.dcentb.http;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Covers the "security" field SwaggerController synthesizes on the copy of the OpenAPI document
 * served to Swagger UI - without it, Swagger UI's "Authorize" dialog has nothing to attach a
 * credential to, so "Try it out" would send every request with no auth headers at all, no matter
 * what was entered. The source document itself only ever declares "components.securitySchemes"
 * plus dcentb's own "x-dcentb.accessControl.securitySchemes" override - never standard OAS
 * "security" - so this mirrors AuthenticationProcessor's own default/override logic.
 */
class SwaggerControllerTest {

    private static final String OPENAPI_JSON = """
            {
              "openapi": "3.1.0",
              "info": {"title": "Test API", "version": "1.0.0"},
              "components": {
                "securitySchemes": {
                  "ApiKeyAuth": {"type": "apiKey", "in": "header", "name": "api-key"},
                  "SelfIssuedJwt": {"type": "http", "scheme": "bearer"}
                }
              },
              "paths": {
                "/unrestricted": {
                  "get": {}
                },
                "/restricted": {
                  "get": {
                    "x-dcentb": {"accessControl": {"securitySchemes": ["ApiKeyAuth"]}}
                  }
                },
                "/open": {
                  "get": {
                    "x-dcentb": {"accessControl": {"securitySchemes": []}}
                  }
                }
              }
            }
            """;

    private JsonObject servedSpec() throws Exception {
        SwaggerController controller = new SwaggerController(
                new ByteArrayResource(OPENAPI_JSON.getBytes(StandardCharsets.UTF_8)));
        return JsonValueFactory.create(controller.openapiSpec()).getJsonObject();
    }

    private JsonObject operation(JsonObject spec, String path) {
        return spec.get("paths").getJsonObject().get(path).getJsonObject().get("get").getJsonObject();
    }

    @Test
    void rootSecurityListsEveryDeclaredScheme() throws Exception {
        JsonObject spec = servedSpec();

        JsonArray security = spec.get("security").getJsonArray();

        assertEquals(2, security.size());
        assertEquals(JsonArray.EMPTY, security.get(0).getJsonObject().get("ApiKeyAuth").getJsonArray());
        assertEquals(JsonArray.EMPTY, security.get(1).getJsonObject().get("SelfIssuedJwt").getJsonArray());
    }

    @Test
    void unrestrictedOperationInheritsRootSecurity() throws Exception {
        JsonObject spec = servedSpec();

        assertNull(operation(spec, "/unrestricted").get("security"));
    }

    @Test
    void restrictedOperationGetsOnlyItsOwnOverride() throws Exception {
        JsonObject spec = servedSpec();

        JsonArray security = operation(spec, "/restricted").get("security").getJsonArray();

        assertEquals(1, security.size());
        assertEquals(JsonArray.EMPTY, security.get(0).getJsonObject().get("ApiKeyAuth").getJsonArray());
    }

    @Test
    void emptyOverrideMeansNoAuthRequired() throws Exception {
        JsonObject spec = servedSpec();

        assertEquals(JsonArray.EMPTY, operation(spec, "/open").get("security").getJsonArray());
    }
}
