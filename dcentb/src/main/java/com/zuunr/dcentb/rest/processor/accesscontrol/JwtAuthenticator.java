package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.auth0.jwk.Jwk;
import com.auth0.jwk.JwkException;
import com.auth0.jwk.JwkProvider;
import com.auth0.jwk.JwkProviderBuilder;
import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.zuunr.dcentb.rest.html.ContentNegotiation;
import com.zuunr.dcentb.rest.html.CookieHeaderParser;
import com.zuunr.dcentb.rest.html.SessionCookie;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.db.MongoJsonDBHandle;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import com.zuunr.json.schema.JsonSchema;
import com.zuunr.mongodb.MongoJsonDB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/**
 * Authenticates requests by verifying a Bearer JWT (RS256) against the public keys
 * published by an OpenID Connect issuer. This is the sub-processor AuthenticationProcessor
 * delegates to for any OAS "components.securitySchemes" entry of type "openIdConnect".
 *
 * The issuer's public keys are located via standard OIDC discovery (RFC-style
 * "openIdConnectUrl" -> discovery document -> "jwks_uri"), so this works with any
 * standards-compliant issuer (Auth0, Okta, Google Identity Platform, ...) without
 * provider-specific code.
 *
 * Configure as a security scheme (one entry per issuer/audience combination - see
 * RequestHandlerProvider.applyExternalOidcSchemes for how several of these can be configured
 * side by side, e.g. an Auth0 browser-login scheme alongside an Entra On-Behalf-Of resource
 * scheme):
 *   components:
 *     securitySchemes:
 *       SomeOidcScheme:
 *         type: openIdConnect
 *         openIdConnectUrl: "https://{issuer}/.well-known/openid-configuration"
 *         x-dcentb:
 *           audience: "{expected-aud-claim}"   # optional; validated if present
 *           userProvisioning:                  # optional; see "User provisioning" below
 *             collection: "oidc-users"
 *             claim: "email"                   # or "oid" for an Entra access token, etc.
 *
 * User provisioning: a verified JWT only proves *identity* (whatever claims the issuer put in
 * it), not this app's own permissions/userId - those come from dcentb's own data, not a
 * third-party issuer's claims. When "userProvisioning" is configured, "authenticatedUser" is
 * looked up by the given claim (default "email") against the configured Mongo collection, and
 * that document - not the raw token claims - becomes "authenticatedUser", the same way
 * ApiKeyAuthenticator's "authenticatedUser" is the matched api-keys document, not the api-key
 * string itself. See OidcUserProvisioner for how that collection gets populated, and
 * dcentb/docs/oidc-providers-tutorial.md for the full picture. Without "userProvisioning"
 * configured, behavior is unchanged: "authenticatedUser" is the raw token claims, as already
 * relied on by a plain machine-to-machine scheme.
 */
public class JwtAuthenticator extends Processor {

    private static final Logger LOGGER = LoggerFactory.getLogger(JwtAuthenticator.class);

    private final String issuer;
    private final String audience;
    private final JwkProvider jwkProvider;
    private final String userProvisioningCollection;
    private final String userProvisioningClaim;
    private final MongoJsonDB mongoJsonDB;

    public JwtAuthenticator(JsonValue config) {
        super(config);

        JsonObject scheme = config.getJsonObject();
        String type = scheme.get("type", JsonValue.NULL).getString();
        if (!"openIdConnect".equals(type)) {
            throw new IllegalArgumentException("JwtAuthenticator only supports securitySchemes of type 'openIdConnect', got: " + type);
        }

        String discoveryUrl = scheme.get("openIdConnectUrl", JsonValue.NULL).getString();
        if (discoveryUrl == null || discoveryUrl.isBlank()) {
            throw new IllegalArgumentException("openIdConnectUrl must be configured for an openIdConnect security scheme");
        }

        JsonObject discoveryDocument = fetchDiscoveryDocument(discoveryUrl);
        this.issuer = discoveryDocument.get("issuer", JsonValue.NULL).getString();
        String jwksUri = discoveryDocument.get("jwks_uri", JsonValue.NULL).getString();
        if (issuer == null || jwksUri == null) {
            throw new IllegalStateException("OIDC discovery document at " + discoveryUrl + " is missing 'issuer' or 'jwks_uri'");
        }

        JsonObject schemeExtras = scheme.get(X_DCENTB, JsonObject.EMPTY).getJsonObject();
        this.audience = schemeExtras.get("audience", JsonValue.NULL).getString();
        this.jwkProvider = buildJwkProvider(jwksUri);

        JsonObject userProvisioning = schemeExtras.get("userProvisioning", JsonObject.EMPTY).getJsonObject();
        String provisioningCollection = userProvisioning.get("collection", JsonValue.NULL).getString();
        if (provisioningCollection != null && !provisioningCollection.isBlank()) {
            this.userProvisioningCollection = provisioningCollection;
            this.userProvisioningClaim = userProvisioning.get("claim", "email").getString();
            this.mongoJsonDB = config.as(MongoJsonDBHandle.class).getMongoJsonDB();
        } else {
            this.userProvisioningCollection = null;
            this.userProvisioningClaim = null;
            this.mongoJsonDB = null;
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

    private static JwkProvider buildJwkProvider(String jwksUri) {
        try {
            return new JwkProviderBuilder(new URL(jwksUri))
                    .cached(10, 24, TimeUnit.HOURS)
                    .rateLimited(10, 1, TimeUnit.MINUTES)
                    .build();
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException("Invalid jwks_uri from discovery document: " + jwksUri, e);
        }
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST).getJsonObject();
        JsonObject requestHeaders = request.get("headers", JsonObject.EMPTY).getJsonObject();
        String token = BearerTokenExtractor.extract(request);

        /*
         * Carries the same credential as the "authorization" header, but for a browser's own,
         * non-header-capable navigation - mirrors ApiKeyAuthenticator's cookie fallback (see
         * html-ui-rendering-design.md section 8). Only ever consulted when no Authorization
         * header is present AND the request negotiated HTML, so JSON/API behavior - including
         * any machine-to-machine scheme's own Bearer-header checks - is unchanged. A
         * cookie-carried ID token has a different "aud" than such a scheme expects, so it
         * simply fails this scheme's own audience check and AuthenticationProcessor moves on to
         * try the matching browser-login scheme (or any other declared alternative) next.
         */
        if ((token == null || token.isEmpty()) && ContentNegotiation.wantsHtml(requestHeaders)) {
            String cookieValue = CookieHeaderParser.parse(requestHeaders).get(SessionCookie.NAME, JsonValue.NULL).getString();
            token = cookieValue == null ? "" : cookieValue;
        }

        if (token == null || token.isEmpty()) {
            return requestContext.put(RESPONSE, BearerTokenExtractor.missingBearerTokenResponse(requestContext));
        }

        try {
            DecodedJWT unverified = JWT.decode(token);
            Jwk jwk = jwkProvider.get(unverified.getKeyId());
            Algorithm algorithm = Algorithm.RSA256((RSAPublicKey) jwk.getPublicKey(), null);

            var verification = JWT.require(algorithm).withIssuer(issuer);
            if (audience != null && !audience.isBlank()) {
                verification = verification.withAudience(audience);
            }

            DecodedJWT verified = verification.build().verify(token);

            String payloadJson = new String(Base64.getUrlDecoder().decode(verified.getPayload()), StandardCharsets.UTF_8);
            JsonObject tokenClaims = JsonValueFactory.create(payloadJson).getJsonObject();

            if (userProvisioningCollection == null) {
                return requestContext.put("authenticatedUser", tokenClaims);
            }
            return lookUpProvisionedUser(requestContext, tokenClaims);
        } catch (JWTVerificationException | JwkException | IllegalArgumentException e) {
            // Deliberately logged, not returned to the caller: the client only ever sees the
            // generic "Invalid bearer token" below, but without this, a misconfigured audience/
            // issuer/clock-skew problem was completely invisible server-side too - see
            // dcentb/docs/oidc-providers-tutorial.md "Troubleshooting".
            LOGGER.warn("JWT verification failed (expected issuer={}, expected audience={}): {}", issuer, audience, e.getMessage());
            return requestContext.put(RESPONSE, BearerTokenExtractor.invalidBearerTokenResponse(requestContext));
        }
    }

    /**
     * 403, not 401: the token itself is already verified at this point, so the caller's
     * *identity* is known - what's missing is dcentb's own provisioning record for it, which is
     * a permissions/authorization gap, not a credential one.
     */
    private JsonObject lookUpProvisionedUser(JsonObject requestContext, JsonObject tokenClaims) {
        String lookupValue = tokenClaims.get(userProvisioningClaim, JsonValue.NULL).getString();
        if (lookupValue == null || lookupValue.isEmpty()) {
            String description = "Token is missing the '" + userProvisioningClaim + "' claim required to look up permissions";
            // required (claim absent) and minLength (claim present but empty) both report the
            // same description, matching the single condition (lookupValue null-or-empty) above.
            JsonSchema schema = JsonObject.EMPTY
                    .put(JsonArray.of("required"), JsonArray.of(userProvisioningClaim))
                    .put(JsonArray.of("description"), description)
                    .put(JsonArray.of("properties", userProvisioningClaim, "minLength"), 1)
                    .put(JsonArray.of("properties", userProvisioningClaim, "description"), description)
                    .as(JsonSchema.class);
            return requestContext.put(RESPONSE, ApiErrorResponses.respond(403, tokenClaims.jsonValue(), schema));
        }

        JsonObject findCommand = JsonObject.EMPTY.put("find", JsonObject.EMPTY
                .put("collection", userProvisioningCollection)
                .put("filter", JsonObject.EMPTY.put("_id", JsonArray.of(JsonObject.EMPTY.put("$eq", lookupValue))))
                .put("limit", 1));
        JsonObject result = mongoJsonDB.runCommand(findCommand);
        JsonArray firstBatch = result.get("cursor", JsonObject.EMPTY).get("firstBatch", JsonArray.EMPTY).getJsonArray();

        if (firstBatch.isEmpty()) {
            // No real request field is at fault here (it's a Mongo lookup result), so this is a
            // deliberate, synthetic violation rather than a validation of a real request field.
            JsonSchema schema = ApiErrorResponses.constFail(JsonArray.EMPTY, "provisioned", JsonValue.TRUE,
                    "Authenticated, but not provisioned in '" + userProvisioningCollection + "'. Contact an administrator.");
            JsonValue instance = JsonObject.EMPTY.put("provisioned", false).jsonValue();
            return requestContext.put(RESPONSE, ApiErrorResponses.respond(403, instance, schema));
        }

        JsonObject authenticatedUser = firstBatch.get(0).getJsonObject().remove("_id");
        return requestContext.put("authenticatedUser", authenticatedUser);
    }
}
