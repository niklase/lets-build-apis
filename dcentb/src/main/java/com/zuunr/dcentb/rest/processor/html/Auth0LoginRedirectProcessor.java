package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.Auth0BrowserLoginConfig;
import com.zuunr.dcentb.rest.html.NextParam;
import com.zuunr.dcentb.rest.html.Pkce;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * "GET /ui/login/auth0" - redirects to Auth0's Universal Login (Authorization Code + PKCE).
 * State, code_verifier and the post-login "next" target travel in short-lived, flow-only
 * cookies scoped to "/ui/callback" - never the long-lived session cookie. See
 * dcentb/docs/auth0-browser-login-tutorial.md.
 */
public class Auth0LoginRedirectProcessor extends Processor {

    private final Auth0BrowserLoginConfig auth0Config;

    public Auth0LoginRedirectProcessor(JsonValue config) {
        super(config);
        this.auth0Config = config.as(Auth0BrowserLoginConfig.class);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        String next = NextParam.fromUri(request.get("uri", JsonValue.NULL).getString());
        String safeNext = NextParam.isSafeRedirectTarget(next) ? next : "/ui";

        String state = Pkce.newState();
        String codeVerifier = Pkce.newCodeVerifier();
        String codeChallenge = Pkce.challengeFor(codeVerifier);

        String authorizeUrl = auth0Config.authorizationEndpoint()
                + "?response_type=code"
                + "&client_id=" + encode(auth0Config.clientId())
                + "&redirect_uri=" + encode(auth0Config.redirectUri())
                + "&scope=" + encode("openid profile email")
                + "&state=" + encode(state)
                + "&code_challenge=" + encode(codeChallenge)
                + "&code_challenge_method=S256";

        JsonObject headers = JsonObject.EMPTY
                .put("location", JsonArray.of(authorizeUrl))
                .put("set-cookie", JsonArray.of(
                        txnCookie("dcentb-auth0-state", state),
                        txnCookie("dcentb-auth0-verifier", codeVerifier),
                        txnCookie("dcentb-auth0-next", safeNext)));

        return requestContext
                .put(UNRESTRICTED_ACCESS, true)
                .put(HTML_ALREADY_RENDERED, true)
                .put(RESPONSE, JsonObject.EMPTY.put("status", 302).put("headers", headers));
    }

    private static String txnCookie(String name, String value) {
        return name + "=" + value + "; HttpOnly; Secure; SameSite=Lax; Path=/ui/callback; Max-Age=300";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
