package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.NextParam;
import com.zuunr.dcentb.rest.html.OidcBrowserLoginConfig;
import com.zuunr.dcentb.rest.html.Pkce;
import com.zuunr.dcentb.rest.html.SchemeNameFromPath;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * "GET /ui/login/{scheme}" - redirects to that scheme's own Universal Login (Authorization
 * Code + PKCE). State, code_verifier and the post-login "next" target travel in short-lived,
 * flow-only cookies scoped to "/ui/callback/{scheme}" - never the long-lived session cookie.
 * See dcentb/docs/oidc-providers-tutorial.md.
 */
public class OidcLoginRedirectProcessor extends Processor {

    private final String schemeName;
    private final OidcBrowserLoginConfig oidcConfig;

    public OidcLoginRedirectProcessor(JsonValue config) {
        super(config);
        this.schemeName = SchemeNameFromPath.extract(config);
        this.oidcConfig = new OidcBrowserLoginConfig(config, schemeName);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        String next = NextParam.fromUri(request.get("uri", JsonValue.NULL).getString());
        String safeNext = NextParam.isSafeRedirectTarget(next) ? next : "/ui";

        String state = Pkce.newState();
        String codeVerifier = Pkce.newCodeVerifier();
        String codeChallenge = Pkce.challengeFor(codeVerifier);

        String authorizeUrl = oidcConfig.authorizationEndpoint()
                + "?response_type=code"
                + "&client_id=" + encode(oidcConfig.clientId())
                + "&redirect_uri=" + encode(oidcConfig.redirectUri())
                + "&scope=" + encode("openid profile email")
                + "&state=" + encode(state)
                + "&code_challenge=" + encode(codeChallenge)
                + "&code_challenge_method=S256";

        String callbackPath = "/ui/callback/" + schemeName;
        JsonObject headers = JsonObject.EMPTY
                .put("location", JsonArray.of(authorizeUrl))
                .put("set-cookie", JsonArray.of(
                        txnCookie("dcentb-oidc-state", state, callbackPath),
                        txnCookie("dcentb-oidc-verifier", codeVerifier, callbackPath),
                        txnCookie("dcentb-oidc-next", safeNext, callbackPath)));

        return requestContext
                .put(UNRESTRICTED_ACCESS, true)
                .put(HTML_ALREADY_RENDERED, true)
                .put(RESPONSE, JsonObject.EMPTY.put("status", 302).put("headers", headers));
    }

    private static String txnCookie(String name, String value, String path) {
        return name + "=" + value + "; HttpOnly; Secure; SameSite=Lax; Path=" + path + "; Max-Age=300";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
