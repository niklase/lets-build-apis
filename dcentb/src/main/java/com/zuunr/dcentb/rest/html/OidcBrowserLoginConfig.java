package com.zuunr.dcentb.rest.html;

import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * Reads a given named "openIdConnect" security scheme plus its "x-dcentb.oidc.&lt;name&gt;"
 * deployment config (clientSecret, redirectUri - see
 * RequestHandlerProvider.applyExternalOidcSchemes) and resolves the issuer's authorization/token
 * endpoints via OIDC discovery - see dcentb/docs/oidc-providers-tutorial.md. One instance per
 * browser-login scheme, so several OIDC providers can offer browser login side by side.
 */
public class OidcBrowserLoginConfig {

    private final String authorizationEndpoint;
    private final String tokenEndpoint;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;

    public OidcBrowserLoginConfig(JsonValue config, String schemeName) {
        JsonObject fullConfig = config.getJsonObject();
        JsonObject scheme = fullConfig.get("components", JsonObject.EMPTY).getJsonObject()
                .get("securitySchemes", JsonObject.EMPTY).getJsonObject()
                .get(schemeName, JsonObject.EMPTY).getJsonObject();

        String discoveryUrl = scheme.get("openIdConnectUrl", JsonValue.NULL).getString();
        if (discoveryUrl == null) {
            throw new IllegalStateException("No '" + schemeName + "' openIdConnect security scheme declared");
        }
        JsonObject discoveryDocument = fetchDiscoveryDocument(discoveryUrl);
        this.authorizationEndpoint = discoveryDocument.get("authorization_endpoint").getString();
        this.tokenEndpoint = discoveryDocument.get("token_endpoint").getString();
        this.clientId = scheme.get("x-dcentb", JsonObject.EMPTY).getJsonObject().get("audience", JsonValue.NULL).getString();

        JsonObject oidcDeployment = fullConfig.get("x-dcentb", JsonObject.EMPTY).getJsonObject()
                .get("oidc", JsonObject.EMPTY).getJsonObject()
                .get(schemeName, JsonObject.EMPTY).getJsonObject();
        this.clientSecret = oidcDeployment.get("clientSecret", JsonValue.NULL).getString();
        this.redirectUri = oidcDeployment.get("redirectUri", JsonValue.NULL).getString();

        if (clientId == null || clientSecret == null || clientSecret.isEmpty() || redirectUri == null) {
            throw new IllegalStateException("OIDC browser login for '" + schemeName + "' requires its scheme's "
                    + "audience (client ID) plus x-dcentb.oidc." + schemeName + ".clientSecret/.redirectUri to be configured");
        }
    }

    private static JsonObject fetchDiscoveryDocument(String discoveryUrl) {
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder(URI.create(discoveryUrl)).GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Failed to fetch OIDC discovery document from " + discoveryUrl + ": HTTP " + response.statusCode());
            }
            return JsonValueFactory.create(response.body()).getJsonObject();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("Failed to fetch OIDC discovery document from " + discoveryUrl, e);
        }
    }

    public String authorizationEndpoint() {
        return authorizationEndpoint;
    }

    public String tokenEndpoint() {
        return tokenEndpoint;
    }

    public String clientId() {
        return clientId;
    }

    public String clientSecret() {
        return clientSecret;
    }

    public String redirectUri() {
        return redirectUri;
    }
}
