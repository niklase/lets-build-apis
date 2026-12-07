package com.zuunr.dcentb.rest.processor.html;

import com.sun.net.httpserver.HttpServer;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Regression test for a real bug: constructing OidcCallbackProcessor for a scheme that
 * configures "userProvisioning" used to NPE deep inside MongoJsonDB's constructor.
 * JwtAuthenticator's Mongo-backed lookup only gets wired up when "x-dcentb.mongodb" is present
 * on the exact JsonValue it's built from - every other JwtAuthenticator instance gets that via
 * AuthenticationProcessor.buildAuthenticator, but OidcCallbackProcessor builds its own directly
 * from the bare security-scheme object, so it has to merge that in itself too.
 */
class OidcCallbackProcessorTest {

    private HttpServer discoveryServer;

    @AfterEach
    void stopServer() {
        if (discoveryServer != null) {
            discoveryServer.stop(0);
        }
    }

    @Test
    @DisplayName("construction with userProvisioning configured does not NPE for lack of Mongo config")
    void constructionWithUserProvisioningConfiguredDoesNotThrow() throws Exception {
        discoveryServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        String issuer = "http://localhost:" + discoveryServer.getAddress().getPort();
        serveJson("/.well-known/jwks.json", "{\"keys\":[]}");
        serveJson("/.well-known/openid-configuration", JsonObject.EMPTY
                .put("issuer", issuer)
                .put("jwks_uri", issuer + "/.well-known/jwks.json")
                .put("authorization_endpoint", issuer + "/authorize")
                .put("token_endpoint", issuer + "/oauth/token")
                .asJson());
        discoveryServer.start();

        JsonValue config = JsonObject.EMPTY
                .put("path", "/ui/callback/Auth0Session")
                .put("components", JsonObject.EMPTY.put("securitySchemes", JsonObject.EMPTY.put("Auth0Session", JsonObject.EMPTY
                        .put("type", "openIdConnect")
                        .put("openIdConnectUrl", issuer + "/.well-known/openid-configuration")
                        .put("x-dcentb", JsonObject.EMPTY
                                .put("audience", "test-client-id")
                                .put("userProvisioning", JsonObject.EMPTY
                                        .put("collection", "oidc-users-test")
                                        .put("claim", "email"))))))
                .put("x-dcentb", JsonObject.EMPTY
                        .put("mongodb", JsonObject.EMPTY
                                .put("connection", "mongodb://admin:adminpassword@localhost:27017/?authSource=admin")
                                .put("db", "dcentb-test"))
                        .put("oidc", JsonObject.EMPTY
                                .put("Auth0Session", JsonObject.EMPTY
                                        .put("clientSecret", "test-secret")
                                        .put("redirectUri", "http://localhost:8080/ui/callback/Auth0Session"))))
                .jsonValue();

        assertDoesNotThrow(() -> new OidcCallbackProcessor(config));
    }

    private void serveJson(String path, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        discoveryServer.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream responseBody = exchange.getResponseBody()) {
                responseBody.write(bytes);
            }
        });
    }
}
