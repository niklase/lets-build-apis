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
 * Reads the "Auth0Session" security scheme plus the "x-dcentb.auth0" deployment config
 * (clientSecret, redirectUri - see RequestHandlerProvider.applyExternalAuth0Config) and
 * resolves the Auth0 tenant's authorization/token endpoints via OIDC discovery - see
 * dcentb/docs/auth0-browser-login-tutorial.md.
 */
public class Auth0BrowserLoginConfig {

    private final String authorizationEndpoint;
    private final String tokenEndpoint;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;

    public Auth0BrowserLoginConfig(JsonValue config) {
        JsonObject fullConfig = config.getJsonObject();
        JsonObject scheme = fullConfig.get("components", JsonObject.EMPTY).getJsonObject()
                .get("securitySchemes", JsonObject.EMPTY).getJsonObject()
                .get("Auth0Session", JsonObject.EMPTY).getJsonObject();

        String discoveryUrl = scheme.get("openIdConnectUrl", JsonValue.NULL).getString();
        if (discoveryUrl == null) {
            throw new IllegalStateException("No 'Auth0Session' openIdConnect security scheme declared");
        }
        JsonObject discoveryDocument = fetchDiscoveryDocument(discoveryUrl);
        this.authorizationEndpoint = discoveryDocument.get("authorization_endpoint").getString();
        this.tokenEndpoint = discoveryDocument.get("token_endpoint").getString();
        this.clientId = scheme.get("x-dcentb", JsonObject.EMPTY).getJsonObject().get("audience", JsonValue.NULL).getString();

        JsonObject auth0Deployment = fullConfig.get("x-dcentb", JsonObject.EMPTY).getJsonObject().get("auth0", JsonObject.EMPTY).getJsonObject();
        this.clientSecret = auth0Deployment.get("clientSecret", JsonValue.NULL).getString();
        this.redirectUri = auth0Deployment.get("redirectUri", JsonValue.NULL).getString();

        if (clientId == null || clientSecret == null || clientSecret.isEmpty() || redirectUri == null) {
            throw new IllegalStateException("Auth0 browser login requires the 'Auth0Session' scheme's audience "
                    + "(client ID) plus dcentb.auth0.client-secret and dcentb.auth0.redirect-uri to be configured");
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
