package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.CookieHeaderParser;
import com.zuunr.dcentb.rest.html.FreemarkerRenderer;
import com.zuunr.dcentb.rest.html.NextParam;
import com.zuunr.dcentb.rest.html.OidcBrowserLoginConfig;
import com.zuunr.dcentb.rest.html.QueryString;
import com.zuunr.dcentb.rest.html.SchemeNameFromPath;
import com.zuunr.dcentb.rest.html.SessionCookie;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.accesscontrol.JwtAuthenticator;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * "GET /ui/callback/{scheme}" - that scheme's Authorization Code redirect target. Exchanges
 * the code for tokens, verifies the ID token by reusing JwtAuthenticator (built for this exact
 * scheme, whose audience is this app's client_id for it - an ID token's own "aud" claim per the
 * OIDC spec), and on success carries that raw, verified ID token as the session cookie - the
 * same "trust the same credential, just over a cookie instead of a header" shape
 * LoginSubmitProcessor already uses for the api-key form. See
 * dcentb/docs/oidc-providers-tutorial.md.
 */
public class OidcCallbackProcessor extends Processor {

    private final String schemeName;
    private final OidcBrowserLoginConfig oidcConfig;
    private final JwtAuthenticator idTokenVerifier;
    private FreemarkerRenderer renderer;

    public OidcCallbackProcessor(JsonValue config) {
        super(config);
        this.schemeName = SchemeNameFromPath.extract(config);
        this.oidcConfig = new OidcBrowserLoginConfig(config, schemeName);
        JsonObject scheme = config.getJsonObject()
                .get("components", JsonObject.EMPTY).getJsonObject()
                .get("securitySchemes", JsonObject.EMPTY).getJsonObject()
                .get(schemeName, JsonObject.EMPTY).getJsonObject();
        // JwtAuthenticator only needs Mongo when the scheme itself configures
        // "userProvisioning" - merged in here the same way AuthenticationProcessor.
        // buildAuthenticator already does for every other JwtAuthenticator instance, since this
        // one is built directly from the bare scheme object rather than through that path.
        JsonObject mongoConfig = config.getJsonObject().get(X_DCENTB, JsonObject.EMPTY).getJsonObject().get("mongodb", JsonObject.EMPTY).getJsonObject();
        JsonObject schemeWithMongo = scheme.put(JsonArray.of(X_DCENTB, "mongodb"), mongoConfig.jsonValue());
        this.idTokenVerifier = schemeWithMongo.jsonValue().as(JwtAuthenticator.class);
    }

    /** Test-only seam: skips the Spring-context lookup renderer() would otherwise do on first use. */
    OidcCallbackProcessor(JsonValue config, FreemarkerRenderer renderer) {
        this(config);
        this.renderer = renderer;
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        JsonObject requestHeaders = request.get("headers", JsonObject.EMPTY).getJsonObject();
        JsonObject cookies = CookieHeaderParser.parse(requestHeaders);
        JsonObject query = QueryString.parse(request.get("uri", JsonValue.NULL).getString());

        String expectedState = cookies.get("dcentb-oidc-state", JsonValue.NULL).getString();
        String actualState = query.get("state", JsonValue.NULL).getString();
        String code = query.get("code", JsonValue.NULL).getString();
        String codeVerifier = cookies.get("dcentb-oidc-verifier", JsonValue.NULL).getString();
        String next = cookies.get("dcentb-oidc-next", JsonValue.NULL).getString();
        String safeNext = NextParam.isSafeRedirectTarget(next) ? next : "/ui";

        if (code == null || expectedState == null || !expectedState.equals(actualState)) {
            return errorPage(requestContext, "Login failed: invalid or expired login attempt. Please try again.");
        }

        JsonObject tokenResponse = exchangeCodeForTokens(code, codeVerifier);
        String idToken = tokenResponse.get("id_token", JsonValue.NULL).getString();
        if (idToken == null) {
            return errorPage(requestContext, "Login failed: '" + schemeName + "' did not return an ID token.");
        }

        JsonObject syntheticRequest = request.put(JsonArray.of("headers", "authorization"), JsonArray.of("Bearer " + idToken));
        JsonObject verification = idTokenVerifier.process(JsonObject.EMPTY.put(REQUEST, syntheticRequest));
        JsonValue verificationResponse = verification.get(RESPONSE);
        if (verificationResponse != null) {
            // JwtAuthenticator's own message distinguishes "the token itself didn't verify"
            // (bad signature/issuer/audience) from "it verified fine but you're not provisioned
            // yet" - collapsing both into one generic message here is exactly what made this
            // impossible to self-diagnose; see dcentb/docs/oidc-providers-tutorial.md.
            String reason = verificationResponse.getJsonObject().get("message", JsonValue.NULL).getString();
            return errorPage(requestContext, "Login failed: " + (reason != null ? reason : "ID token could not be verified."));
        }

        String callbackPath = "/ui/callback/" + schemeName;
        JsonObject headers = JsonObject.EMPTY
                .put("location", JsonArray.of(safeNext))
                .put("set-cookie", JsonArray.of(
                        SessionCookie.NAME + "=" + idToken + "; HttpOnly; Secure; SameSite=Lax; Path=/",
                        clearTxnCookie("dcentb-oidc-state", callbackPath),
                        clearTxnCookie("dcentb-oidc-verifier", callbackPath),
                        clearTxnCookie("dcentb-oidc-next", callbackPath)));
        return requestContext
                .put(UNRESTRICTED_ACCESS, true)
                .put(HTML_ALREADY_RENDERED, true)
                .put(RESPONSE, JsonObject.EMPTY.put("status", 303).put("headers", headers));
    }

    private JsonObject exchangeCodeForTokens(String code, String codeVerifier) {
        String form = "grant_type=authorization_code"
                + "&client_id=" + encode(oidcConfig.clientId())
                + "&client_secret=" + encode(oidcConfig.clientSecret())
                + "&code=" + encode(code)
                + "&code_verifier=" + encode(codeVerifier == null ? "" : codeVerifier)
                + "&redirect_uri=" + encode(oidcConfig.redirectUri());

        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder(URI.create(oidcConfig.tokenEndpoint()))
                    .header("content-type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("'" + schemeName + "' token exchange failed: HTTP " + response.statusCode() + " " + response.body());
            }
            return JsonValueFactory.create(response.body()).getJsonObject();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("'" + schemeName + "' token exchange failed", e);
        }
    }

    private static String clearTxnCookie(String name, String path) {
        return name + "=; HttpOnly; Secure; SameSite=Lax; Path=" + path + "; Max-Age=0";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private JsonObject errorPage(JsonObject requestContext, String message) {
        String html = renderer().render("login.ftlh", JsonObject.EMPTY.put("next", "/ui").put("errorMessage", message));
        return requestContext
                .put(UNRESTRICTED_ACCESS, true)
                .put(HTML_ALREADY_RENDERED, true)
                .put(RESPONSE, JsonObject.EMPTY
                        .put("status", 200)
                        .put("headers", JsonObject.EMPTY.put("content-type", JsonArray.of("text/html; charset=utf-8")))
                        .put("body", html));
    }

    private FreemarkerRenderer renderer() {
        if (renderer == null) {
            renderer = FreemarkerRenderer.fromApplicationContext();
        }
        return renderer;
    }
}
