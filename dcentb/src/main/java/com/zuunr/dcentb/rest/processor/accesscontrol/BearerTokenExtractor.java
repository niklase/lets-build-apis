package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.schema.JsonSchema;

/**
 * Shared by every JWT-based Authenticator (JwtAuthenticator, SharedSecretJwtAuthenticator).
 */
final class BearerTokenExtractor {

    private static final JsonArray REQUEST_HEADERS = JsonArray.of("request", "headers");

    private BearerTokenExtractor() {
    }

    static String extract(JsonObject request) {
        JsonArray authorizationHeader = request.get("headers", JsonObject.EMPTY).get("authorization", JsonArray.EMPTY).getJsonArray();

        return authorizationHeader.stream()
                .map(JsonValue::getString)
                .filter(value -> value != null && value.regionMatches(true, 0, "Bearer ", 0, 7))
                .map(value -> value.substring(7).trim())
                .findFirst()
                .orElse(null);
    }

    /**
     * 401 response for a missing (or wrong-scheme) bearer token, validated against the real
     * requestContext so "field" points at the real header location rather than an invented one.
     * A completely absent "authorization" header fails "required"; one present but not
     * Bearer-prefixed fails "contains" - both report the same "Missing bearer token" message,
     * matching the single condition (extract() returning null) both authenticators check for.
     */
    static JsonObject missingBearerTokenResponse(JsonObject requestContext) {
        JsonSchema schema = JsonObject.EMPTY
                .put(JsonArray.of("properties", "request", "properties", "headers", "required"), JsonArray.of("authorization"))
                .put(JsonArray.of("properties", "request", "properties", "headers", "description"), "Missing bearer token")
                .put(JsonArray.of("properties", "request", "properties", "headers", "properties", "authorization", "contains", "pattern"), "^Bearer ")
                .put(JsonArray.of("properties", "request", "properties", "headers", "properties", "authorization", "description"), "Missing bearer token")
                .as(JsonSchema.class);
        return ApiErrorResponses.respond(401, requestContext.jsonValue(), schema);
    }

    /**
     * 401 response for a bearer token that was present but failed verification (signature,
     * expiry, issuer/audience, ...) - not expressible as a JSON Schema constraint, so this
     * forces a deliberate mismatch at the real header location instead.
     */
    static JsonObject invalidBearerTokenResponse(JsonObject requestContext) {
        JsonSchema schema = ApiErrorResponses.constFail(REQUEST_HEADERS, "authorization", JsonValue.NULL, "Invalid bearer token");
        return ApiErrorResponses.respond(401, requestContext.jsonValue(), schema);
    }
}
