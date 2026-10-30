package com.zuunr.dcentb.http;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@RestController
public class SwaggerController {

    private static final Set<String> HTTP_METHODS = Set.of(
            "get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final Resource openapiResource;

    public SwaggerController(@Value("${dcentb.openapi.file:classpath:demo.openapi.json}") Resource openapiResource) {
        this.openapiResource = openapiResource;
    }

    @GetMapping(value = "/swagger", produces = MediaType.TEXT_HTML_VALUE)
    public String swaggerUi() {
        return """
                <!DOCTYPE html>
                <html>
                  <head>
                    <title>API Docs</title>
                    <meta charset="utf-8"/>
                    <meta name="viewport" content="width=device-width, initial-scale=1">
                    <link rel="stylesheet" href="https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui.css">
                  </head>
                  <body>
                    <div id="swagger-ui"></div>
                    <script src="https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui-bundle.js"></script>
                    <script src="https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui-standalone-preset.js"></script>
                    <script>
                      SwaggerUIBundle({
                        url: "/swagger/openapi.json",
                        dom_id: "#swagger-ui",
                        deepLinking: true,
                        presets: [SwaggerUIBundle.presets.apis, SwaggerUIStandalonePreset],
                        plugins: [SwaggerUIBundle.plugins.DownloadUrl],
                        layout: "StandaloneLayout"
                      })
                    </script>
                  </body>
                </html>
                """;
    }

    @GetMapping(value = "/swagger/openapi.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public String openapiSpec() throws IOException {
        JsonObject spec = JsonValueFactory.create(
                new String(openapiResource.getInputStream().readAllBytes())
        ).getJsonObject();

        if (spec.get("info") == null) {
            spec = spec.put("info", com.zuunr.json.JsonObject.EMPTY
                    .put("title", "API")
                    .put("version", "1.0.0")
                    .jsonValue());
        }

        spec = withSecurityForSwaggerUi(spec);

        return spec.asJson();
    }

    /**
     * dcentb itself never relies on the standard OAS "security" field - it only needs
     * OR-alternatives between schemes (see AuthenticationProcessor's own doc comment), which
     * it expresses via the custom "x-dcentb.accessControl.securitySchemes" override instead.
     * But Swagger UI's "Authorize" dialog only attaches a credential to a request if the
     * operation declares a matching "security" requirement - without it, "Try it out" sends no
     * auth headers at all, no matter what was entered in Authorize. So this synthesizes
     * "security" on the copy served to the browser only, mirroring AuthenticationProcessor's own
     * default/override logic, without touching the source OpenAPI document.
     */
    private static JsonObject withSecurityForSwaggerUi(JsonObject spec) {
        Set<String> schemeNames = spec.get("components", JsonObject.EMPTY).getJsonObject()
                .get("securitySchemes", JsonObject.EMPTY).getJsonObject()
                .keySet();
        if (schemeNames.isEmpty()) {
            return spec;
        }

        spec = spec.put("security", securityRequirement(schemeNames));

        JsonObject paths = spec.get("paths", JsonObject.EMPTY).getJsonObject();
        for (String path : paths.keySet()) {
            JsonObject pathItem = paths.get(path).getJsonObject();
            for (String method : pathItem.keySet()) {
                if (!HTTP_METHODS.contains(method)) {
                    continue;
                }
                JsonObject operation = pathItem.get(method).getJsonObject();
                JsonValue override = operation.get(Processor.X_DCENTB, JsonObject.EMPTY).getJsonObject()
                        .get("accessControl", JsonObject.EMPTY).getJsonObject()
                        .get("securitySchemes");
                if (override != null) {
                    spec = spec.put(JsonArray.of("paths", path, method, "security"),
                            securityRequirement(asStrings(override.getJsonArray())));
                }
            }
        }

        return spec;
    }

    private static JsonArray securityRequirement(Iterable<String> schemeNames) {
        JsonArray requirement = JsonArray.EMPTY;
        for (String schemeName : schemeNames) {
            requirement = requirement.add(JsonObject.EMPTY.put(schemeName, JsonArray.EMPTY).jsonValue());
        }
        return requirement;
    }

    private static List<String> asStrings(JsonArray array) {
        List<String> result = new ArrayList<>();
        for (JsonValue value : array) {
            result.add(value.getString());
        }
        return result;
    }
}