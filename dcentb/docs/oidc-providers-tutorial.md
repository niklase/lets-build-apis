# Tutorial: OIDC browser login and resource validation for dcentb-students-demo

This is a step-by-step guide for adding real OIDC-based login and token validation to
`dcentb-students-demo`, running locally on `http://localhost:8080`. It covers two things that
share the same underlying mechanism:

- **Browser login** - clicking "Log in with Auth0" on `/ui/login`, authenticating at an OIDC
  provider's hosted login page, and landing back on `/ui` with a session. Originally written
  against Auth0; nothing about it is Auth0-specific.
- **Resource validation for a second, independent issuer** - e.g. accepting Entra ID access
  tokens obtained via an On-Behalf-Of (OBO) exchange, side by side with Auth0 browser login,
  with zero new Java code.

## 0. Where things stand today

- `dcentb-students-demo` (`public/dcentb-students-demo`) is a thin OpenAPI document on top of
  the generic `dcentb` framework (`public/dcentb`). All HTTP handling, auth, and HTML rendering
  live in `dcentb`; the demo module contributes zero framework code.
- `dcentb` verifies Bearer JWTs issued by **any standards-compliant OIDC issuer** - `JwtAuthenticator`
  does OIDC discovery + JWKS verification generically; nothing in it is tied to one provider. See
  its own Javadoc.
- `dcentb` also has a complete cookie-based browser login flow (`GET/POST /ui/login`,
  `POST /ui/logout`), originally API-key only (`templates/html-ui/login.ftlh` →
  `ApiKeyAuthenticator`). See `docs/html-ui-rendering-design.md` section 8 for that design.
- What this tutorial adds is a **browser redirect login** on top of that, plus a worked example
  of a *second*, independent OIDC scheme (Entra OBO) requiring no browser login at all - both
  configured declaratively, through the same mechanism, with no provider-specific Java.

**Security note before you start:** `public/dcentb/oidc-example.readme` contains what look like
real Auth0 `client_id`/`client_secret`/JWT values for tenant `2xx.eu.auth0.com`. If that tenant is
real and not a disposable test tenant, rotate those credentials before going further, and don't
reuse them in anything you publish. This tutorial uses placeholders throughout.

---

## 1. Why one generic mechanism, not provider-specific code

Before wiring anything up, it's worth being explicit about what's actually provider-specific
here, because it's less than the Auth0-flavored names in earlier drafts of this tutorial
suggested:

- **Already generic, no new code needed per provider:** `JwtAuthenticator` (OIDC discovery +
  JWKS signature check + `iss`/`aud` match) and `AuthenticationProcessor` (tries every declared
  `components.securitySchemes` entry as an OR-alternative). These already work with Auth0, Entra,
  Okta, Google, ... unchanged.
- **Generic in *logic*, renamed to stop implying otherwise:** the browser-login flow
  (`OidcLoginRedirectProcessor`/`OidcCallbackProcessor`/`OidcBrowserLoginConfig`) is a plain
  OIDC Authorization Code + PKCE exchange against whatever `authorization_endpoint`/
  `token_endpoint` that scheme's own OIDC discovery document returns - nothing inside ever
  assumed Auth0. Likewise `OidcUserProvisioner` (claim → permissions lookup): the claim name is a
  config value (`"email"`, `"oid"`, ...), not something the Java knows about.
- **Genuinely provider-specific, kept as config, not code:** each scheme's own discovery URL
  (tenant-specific), expected `audience`, and - only for browser login - `clientId`/
  `clientSecret`/`redirectUri`.
- **Deliberately *not* abstracted: the OBO/token-exchange grant itself.** Microsoft's
  On-Behalf-Of grant (`grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer` +
  `requested_token_use=on_behalf_of`) is a different wire protocol from the standardized RFC 8693
  Token Exchange (`grant_type=urn:ietf:params:oauth:grant-type:token-exchange`, different param
  names) that other providers use. Pretending these are interchangeable would hide a real
  protocol mismatch, so the OBO exchange (done by `students-web-A`, a separate module - see
  `public/students-web-a`) is written against Microsoft's specific shape, not a fictional
  generic one. `dcentb`/`students-api-B`'s role is only ever to *verify* the resulting access
  token, which is the part that's genuinely provider-agnostic.

The unit of configuration throughout is a **security scheme**, not a "provider": one Auth0
tenant already needs two schemes today (one for machine-to-machine access tokens, a separate one
with a different audience for browser-login ID tokens), so "provider" would be the wrong
grouping.

---

## 2. Configuring one or more OIDC security schemes - injected, not checked in

`AuthenticationProcessor` builds (and OIDC-discovery-fetches) a `JwtAuthenticator` for *every*
declared scheme the moment any protected operation is first hit - not lazily per scheme. A
scheme with a placeholder/incomplete config checked straight into `students-demo.openapi.json`
would break every authenticated request the instant it's declared. So instead of hand-editing
the OpenAPI document for anything involving a secret, `RequestHandlerProvider.
applyExternalOidcSchemes` injects schemes dynamically at startup from a deployment-supplied JSON
array - the same "merge in, never check in" idiom already used for the Mongo connection string -
and only entries that are fully configured actually get wired up. With nothing configured,
nothing changes for any existing deployment or test.

A scheme that needs **no secret** (no browser login, just Bearer-token verification - e.g. the
existing Auth0 machine-to-machine scheme, or the new `EntraOBO` scheme added below) can instead
just be checked directly into `components.securitySchemes`, exactly as `Auth0Session` already is
in `students-demo.openapi.json` - there's no secret to protect, so there's nothing the
dynamic-injection mechanism buys you there.

Each entry in the deployment-supplied array is one *security scheme*:

```json
[
  {
    "name": "Auth0Session",
    "openIdConnectUrl": "https://2xx.eu.auth0.com/.well-known/openid-configuration",
    "clientId": "AUTH0_BROWSER_CLIENT_ID",
    "clientSecret": "AUTH0_BROWSER_CLIENT_SECRET",
    "redirectUri": "http://localhost:8080/ui/callback/Auth0Session",
    "browserLogin": true,
    "userProvisioning": { "collection": "oidc-users", "claim": "email" }
  }
]
```

`browserLogin: true` additionally registers that scheme's own `/ui/login/<name>` and
`/ui/callback/<name>` routes (see step 10) and requires `clientId`/`clientSecret`/`redirectUri`;
its `audience` is always forced to equal `clientId` (an ID token's `aud` *is* the client_id per
the OIDC spec - not an independently configurable value). A plain resource-validation entry
(`browserLogin` omitted or `false`) only needs `name`/`openIdConnectUrl`, plus whatever
`audience`/`userProvisioning` it wants to declare.

No operation in `students-demo.openapi.json` overrides `x-dcentb.accessControl.securitySchemes`
today, so `AuthenticationProcessor` already tries *every* declared scheme as an OR-alternative on
every endpoint (and on `/ui`, via `CollectionsIndexRequestHandler`). Every scheme - checked-in or
injected - is tried automatically everywhere alongside `ApiKeyAuth` and `SelfIssuedJwt` - no
per-path changes needed.

---

## 3. Add `x-ui` metadata so `/ui` has something to render

`students-demo.openapi.json` currently declares no `x-ui.properties` on its schemas, so the
generic `/ui` dashboard/collection/item pages render empty. Add `x-ui` to `Students_item_v1` and
`Teachers_item_v1` in `components.schemas`, following `dcentb-todo-demo`'s `todo-api.openapi.json`
pattern:

```json
"Students_item_v1": {
  "type": "object",
  "x-ui": {
    "properties": [
      {"name": "name", "displayName": {"en_US": "Name"}},
      {"name": "studentId", "displayName": {"en_US": "Student ID"}},
      {"name": "grade", "displayName": {"en_US": "Grade"}},
      {"name": "attendancePercent", "displayName": {"en_US": "Attendance %"}},
      {"name": "email", "displayName": {"en_US": "Email"}},
      {"name": "teacherId", "displayName": {"en_US": "Teacher ID"}}
    ]
  },
  "properties": { "...": "unchanged" }
}
```

Do the same for `Teachers_item_v1` with `name`, `teacherId`, `status`.

---

## 4. Add the PKCE helper

New file `public/dcentb/src/main/java/com/zuunr/dcentb/rest/html/Pkce.java`:

```java
package com.zuunr.dcentb.rest.html;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/** PKCE (RFC 7636) code_verifier/code_challenge and OAuth "state" generation for the Authorization Code flow. */
public final class Pkce {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Pkce() {
    }

    public static String newCodeVerifier() {
        return randomUrlSafeString(32);
    }

    public static String newState() {
        return randomUrlSafeString(16);
    }

    public static String challengeFor(String codeVerifier) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] digest = sha256.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String randomUrlSafeString(int byteLength) {
        byte[] bytes = new byte[byteLength];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
```

---

## 5. Add the OIDC browser-login config reader

New file `public/dcentb/src/main/java/com/zuunr/dcentb/rest/html/OidcBrowserLoginConfig.java`.
Given a scheme name, it reads that scheme's `openIdConnectUrl` and `audience` (= client ID),
resolves `authorization_endpoint`/`token_endpoint` from the same OIDC discovery document
`JwtAuthenticator` already fetches, and reads the client secret and redirect URI from deployment
config under `x-dcentb.oidc.<name>` (step 10 - the client secret must never live in the checked-in
OpenAPI document):

```java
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
 * Reads a given named "openIdConnect" security scheme plus its "x-dcentb.oidc.<name>"
 * deployment config (clientSecret, redirectUri - see
 * RequestHandlerProvider.applyExternalOidcSchemes) and resolves the issuer's authorization/token
 * endpoints via OIDC discovery. One instance per browser-login scheme, so several OIDC
 * providers can offer browser login side by side.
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

    public String authorizationEndpoint() { return authorizationEndpoint; }
    public String tokenEndpoint() { return tokenEndpoint; }
    public String clientId() { return clientId; }
    public String clientSecret() { return clientSecret; }
    public String redirectUri() { return redirectUri; }
}
```

Also add the small shared helper both login-flow processors use to recover which scheme a given
`/ui/login/<name>`/`/ui/callback/<name>` request is for, straight from their own operation's
`path` (these are fixed, synthetic paths - see step 10 - not a declared path parameter):

```java
package com.zuunr.dcentb.rest.html;

import com.zuunr.json.JsonValue;

public final class SchemeNameFromPath {

    private SchemeNameFromPath() {
    }

    public static String extract(JsonValue operationConfig) {
        String path = operationConfig.getJsonObject().get("path").getString();
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
```

(This duplicates `JwtAuthenticator`'s small `fetchDiscoveryDocument` helper rather than factoring
it out - two ~12-line copies of a stable, trivial HTTP call is clearer here than introducing a
shared utility class for a single caller.)

---

## 6. Add the login-redirect handler (`GET /ui/login/{scheme}`)

This starts the flow: generate `state` + PKCE `code_verifier`, stash them (plus the original
`next` target) in short-lived cookies scoped to `/ui/callback/{scheme}` only, then redirect to
that scheme's own login page.

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/html/OidcLoginRedirectProcessor.java`:

```java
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
```

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/requesthandler/html/OidcLoginRedirectRequestHandler.java`:

```java
package com.zuunr.dcentb.rest.requesthandler.html;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.html.OidcLoginRedirectProcessor;
import com.zuunr.json.JsonValue;

/** "GET /ui/login/{scheme}" - no AuthenticationProcessor: must be reachable with no credential, like /ui/login. */
public class OidcLoginRedirectRequestHandler extends RequestHandlerBase {

    private final Processor[] processors;

    public OidcLoginRedirectRequestHandler(JsonValue config) {
        super(config);
        processors = new Processor[]{config.as(OidcLoginRedirectProcessor.class)};
    }

    @Override
    public Processor[] getProcessors() {
        return processors;
    }
}
```

---

## 7. Add the callback handler (`GET /ui/callback/{scheme}`)

This exchanges the authorization code for tokens, verifies the ID token by **reusing
`JwtAuthenticator`** (constructed for this exact scheme, so the audience check is exactly "does
`aud` equal our client ID" per the OIDC spec), and - on success - carries that raw, verified ID
token as the session cookie, the same "trust the same credential, just over a cookie instead of a
header" shape `LoginSubmitProcessor` already uses for the api-key form.

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/html/OidcCallbackProcessor.java`:

```java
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
```

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/requesthandler/html/OidcCallbackRequestHandler.java`:

```java
package com.zuunr.dcentb.rest.requesthandler.html;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.html.OidcCallbackProcessor;
import com.zuunr.json.JsonValue;

/** "GET /ui/callback/{scheme}" - no AuthenticationProcessor: the caller has no session yet. */
public class OidcCallbackRequestHandler extends RequestHandlerBase {

    private final Processor[] processors;

    public OidcCallbackRequestHandler(JsonValue config) {
        super(config);
        processors = new Processor[]{config.as(OidcCallbackProcessor.class)};
    }

    @Override
    public Processor[] getProcessors() {
        return processors;
    }
}
```

---

## 8. Let `JwtAuthenticator` read the session cookie too

For the ID token stored in the `dcentb-html-session` cookie to authenticate ordinary page/API
requests (not just the callback itself), `JwtAuthenticator` has the same cookie fallback
`ApiKeyAuthenticator` already has - consulted only when there's no `Authorization` header **and**
the request negotiated HTML, so JSON/API behavior (including any machine-to-machine scheme) is
unaffected. This is already in place; no change needed here if you're following this tutorial on
current `dcentb`.

This is safe for any plain machine-to-machine scheme too: a cookie-carried ID token has `aud` =
client ID, so it will simply fail that scheme's own `aud` check and `AuthenticationProcessor`
moves on to try the matching browser-login scheme next, which succeeds.

---

## 9. Provision permissions for OIDC-authenticated users

A verified JWT only proves *identity* - whatever claims the issuer put in it. It says nothing
about this app's own permissions/`userId`, because those are dcentb's data, not a third-party
issuer's. So logging in via any OIDC scheme alone gets you authenticated but, with nothing else,
with zero permissions - every operation's `PreOperationAccessController` matches a caller's
`authenticatedUser.permissions` array against that operation's declared `permissionSchemas` by
exact string match, and an empty array matches nothing, which means 403 on everything.

The fix follows the exact same shape `ApiKeyProvisioner` already uses for api-keys: a Mongo
collection holding `{id, permissions, ...}` per person, provisioned declaratively from the
OpenAPI document, looked up at authentication time. The only difference is *what* identifies the
person - an api-key is a secret dcentb itself generates, but a human's email address (or an
Entra `oid`) is already known to whoever administers the app, so entries are upserted by that
value instead of a freshly minted credential.

### How the lookup works

`JwtAuthenticator` supports an optional `userProvisioning` block on an `openIdConnect` scheme:

```json
"Auth0Session": {
  "type": "openIdConnect",
  "openIdConnectUrl": "...",
  "x-dcentb": {
    "audience": "...",
    "userProvisioning": { "collection": "oidc-users", "claim": "email" }
  }
}
```

When configured, after verifying the token's signature, `JwtAuthenticator` takes the configured
claim (`email` here, requested via `scope=openid profile email` in step 6) and looks it up as
`_id` in the configured collection. The **matched document - not the raw token claims - becomes
`authenticatedUser`**, exactly as `ApiKeyAuthenticator`'s `authenticatedUser` is the matched
`api-keys` document, not the api-key string itself:

- Match found → `authenticatedUser` = that document (minus `_id`), so its `permissions`/`userId`
  flow into `PreOperationAccessController` exactly like an api-key-authenticated caller's do.
- No match → `403 "Authenticated, but not provisioned in '<collection>'. Contact an
  administrator."` - deliberately 403, not 401: the token is valid and the identity is known,
  what's missing is dcentb's own authorization record for it.
- Claim missing from the token → `403` with a message saying so.

Without `userProvisioning` configured, behavior is unchanged - `authenticatedUser` is the raw
token claims, exactly as the existing machine-to-machine `Auth0` scheme already relies on.

### The provisioner

New file `public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/accesscontrol/OidcUserProvisioner.java`:

```java
package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.mongodb.MongoJsonDB;

/**
 * Provisions the collection JwtAuthenticator's userProvisioning lookup reads from (default
 * "oidc-users") from the OpenAPI document's "x-dcentb.oidcUserGeneration" array. One shared
 * collection serves every configured scheme: which claim is looked up ("email", "oid", ...) is a
 * property of the scheme doing the lookup, not of this collection.
 */
public class OidcUserProvisioner {

    public static final String DEFAULT_COLLECTION = "oidc-users";

    public void provision(JsonObject openApiDocument) {
        JsonValue entriesValue = openApiDocument.get(JsonArray.of("x-dcentb", "oidcUserGeneration"));
        if (entriesValue == null) {
            return;
        }
        JsonArray entries = entriesValue.getJsonArray();
        if (entries == null || entries.isEmpty()) {
            return;
        }

        JsonObject xDcentb = openApiDocument.get("x-dcentb", JsonObject.EMPTY).getJsonObject();
        JsonObject mongoConfig = xDcentb.get("mongodb", JsonObject.EMPTY).getJsonObject();
        MongoJsonDB mongoJsonDB = mongoConfig.as(MongoJsonDB.class);
        String collection = xDcentb.get("oidc", JsonObject.EMPTY).get("userCollection", DEFAULT_COLLECTION).getString();

        for (int i = 0; i < entries.size(); i++) {
            provisionEntry(entries.get(i).getJsonObject(), mongoJsonDB, collection);
        }
    }

    private void provisionEntry(JsonObject entry, MongoJsonDB mongoJsonDB, String collection) {
        String id = entry.get("id").getString();

        JsonObject query = JsonObject.EMPTY.put("_id", JsonArray.of(JsonObject.EMPTY.put("$eq", id)));
        JsonObject update = JsonObject.EMPTY.put("$set", entry);
        JsonObject command = JsonObject.EMPTY.put("findAndModify", JsonObject.EMPTY
                .put("collection", collection)
                .put("query", query)
                .put("update", update)
                .put("upsert", true));

        mongoJsonDB.runCommand(command);
        System.out.println("[dcentb] oidc user provisioned  id=" + id
                + "  permissions=" + entry.get("permissions", JsonArray.EMPTY));
    }
}
```

Wired alongside the other two provisioners in `RequestHandlerProvider`'s constructor:

```java
new ApiKeyProvisioner().provision(effectiveDocument);
new JwtSecretProvisioner().provision(effectiveDocument);
new OidcUserProvisioner().provision(effectiveDocument);
```

### Granting yourself (or anyone else) permissions

In `public/dcentb-students-demo/src/main/resources/students-demo.openapi.json`, under the
top-level `"x-dcentb"` object (next to the existing `"apiKeyGeneration"`), add an
`"oidcUserGeneration"` entry for each person you want to grant access to:

```json
"oidcUserGeneration": [
  {
    "id": "you@example.com",
    "userId": "admin-google-1",
    "permissions": ["admin"]
  },
  {
    "id": "0a1b2c3d-...-entra-oid",
    "userId": "teacher-A",
    "permissions": ["teacher"],
    "teacherId": "teacher-A"
  }
]
```

`"id"` is whatever claim value the relevant scheme's `userProvisioning.claim` looks up by - an
email address for `Auth0Session`, an Entra `oid` for `EntraOBO`. The permission *names*
(`"admin"`/`"teacher"`/`"student"`) must be exactly the same strings already declared in
`x-dcentb.collections.<collection>.permissions.*` and each operation's
`x-dcentb.accessControl.permissionSchemas.*` - `PreOperationAccessController` does plain string
lookups, nothing fuzzy. `teacherId`/`studentId` (whatever a given permission's schema expects via
a `$data: "/authenticatedUser/userId"` or `/authenticatedUser/teacherId"` pointer) go in the same
entry alongside `permissions`.

Restart the app and these get upserted into the `oidc-users` collection automatically (see the
`[dcentb] oidc user provisioned ...` log line). For a one-off change without a restart, you can
also edit the collection directly, e.g. via `mongosh`:

```js
use students-demo
db["oidc-users"].updateOne(
  { _id: "you@example.com" },
  { $set: { userId: "admin-google-1", permissions: ["admin"] } },
  { upsert: true }
)
```

The repo's committed `students-demo.openapi.json` ships `"oidcUserGeneration": []` (empty) -
deliberately no fake placeholder email - so nothing gets auto-provisioned until you add your own
entry with your real address or oid.

---

## 10. Register the new routes

In `public/dcentb/src/main/java/com/zuunr/dcentb/rest/controller/RequestHandlerProvider.java`,
browser-login routes are synthesized dynamically, per configured scheme, not as a fixed literal
list:

```java
private static final String[] HTML_UI_PATHS = {"/ui", "/ui/login", "/ui/logout"};
```

`withHtmlUiPaths` reads which scheme names need browser login from
`x-dcentb.oidc.browserLoginSchemes` (written by `applyExternalOidcSchemes`, see below), checks
each synthesized `/ui/login/<name>`/`/ui/callback/<name>` for collisions the same way the fixed
paths already are, and adds one `/ui/login/<name>` + `/ui/callback/<name>` pair per entry:

```java
JsonArray browserLoginSchemeNames = document.get(JsonArray.of(Processor.X_DCENTB, "oidc", "browserLoginSchemes"), JsonArray.EMPTY).getJsonArray();
// ... collision checks against HTML_UI_PATHS plus these dynamic ones ...

JsonObject browserLoginPaths = JsonObject.EMPTY;
for (JsonValue schemeNameValue : browserLoginSchemeNames) {
    String schemeName = schemeNameValue.getString();
    browserLoginPaths = browserLoginPaths
            .put("/ui/login/" + schemeName, JsonObject.EMPTY
                    .put("get", JsonObject.EMPTY.put("summary", "Log in with " + schemeName).jsonValue()).jsonValue())
            .put("/ui/callback/" + schemeName, JsonObject.EMPTY
                    .put("get", JsonObject.EMPTY.put("summary", schemeName + " login callback").jsonValue()).jsonValue());
}

paths = paths
        .put("/ui", JsonObject.EMPTY.put("get", dashboardOperation.jsonValue()))
        .put("/ui/login", JsonObject.EMPTY
                .put("get", JsonObject.EMPTY.put("summary", "Log in").jsonValue())
                .put("post", JsonObject.EMPTY.put("summary", "Log in").jsonValue()))
        .put("/ui/logout", JsonObject.EMPTY.put("post", JsonObject.EMPTY.put("summary", "Log out").jsonValue()))
        .putAll(browserLoginPaths);
```

Then thread OIDC scheme config through the same way the Mongo connection string already is - as
externally-supplied deployment config, merged into the document, never checked into the OpenAPI
JSON itself (unless, like `EntraOBO` below, the scheme needs no secret at all):

```java
@Autowired
public RequestHandlerProvider(
        @Value("${dcentb.openapi.file:classpath:demo.openapi.json}") Resource resource,
        @Value("${dcentb.mongodb.connection:mongodb://admin:adminpassword@localhost:27017/?authSource=admin}") String mongodbConnectionString,
        @Value("${dcentb.mongodb.db:}") String databaseName,
        @Value("${dcentb.oidc.schemes-json:[]}") String oidcSchemesJson
) throws IOException {
    this(
            MultiFileOpenApiDocumentAssembler.assemble(resource),
            JsonObject.EMPTY.put("connection", mongodbConnectionString).put("db", databaseName),
            JsonValueFactory.create(oidcSchemesJson).getJsonArray()
    );
}

public RequestHandlerProvider(JsonObject openApiDocument) {
    this(openApiDocument, JsonObject.EMPTY, JsonArray.EMPTY);
}

public RequestHandlerProvider(JsonObject openApiDocument, JsonObject mongoDbConfig) {
    this(openApiDocument, mongoDbConfig, JsonArray.EMPTY);
}

public RequestHandlerProvider(JsonObject openApiDocument, JsonObject mongoDbConfig, JsonArray oidcSchemes) {
    JsonObject configuredDocument = applyExternalMongoConfig(openApiDocument, mongoDbConfig);
    configuredDocument = applyExternalOidcSchemes(configuredDocument, oidcSchemes);
    JsonObject effectiveDocument = configuredDocument.as(EffectiveOpenApiDoc.class).getJsonValue().getJsonObject();
    effectiveDocument = withHtmlUiPaths(effectiveDocument);
    effectiveDocument = effectiveDocument.as(EffectiveXUi.class).getJsonValue().getJsonObject();
    new ApiKeyProvisioner().provision(effectiveDocument);
    new JwtSecretProvisioner().provision(effectiveDocument);
    new OidcUserProvisioner().provision(effectiveDocument);
    pathConfigMapper = setupPathConfigMapper(effectiveDocument);
}
```

`applyExternalOidcSchemes` - one entry per security scheme, not per "provider" (see step 1):

```java
private static JsonObject applyExternalOidcSchemes(JsonObject openApiDocument, JsonArray oidcSchemes) {
    JsonObject document = openApiDocument;
    JsonArray browserLoginNames = JsonArray.EMPTY;

    for (JsonValue entryValue : oidcSchemes) {
        JsonObject entry = entryValue.getJsonObject();
        String name = entry.get("name", JsonValue.NULL).getString();
        String openIdConnectUrl = entry.get("openIdConnectUrl", JsonValue.NULL).getString();
        boolean browserLogin = Boolean.TRUE.equals(entry.get("browserLogin", JsonValue.FALSE).getBoolean());
        String clientId = entry.get("clientId", JsonValue.NULL).getString();
        String clientSecret = entry.get("clientSecret", JsonValue.NULL).getString();
        String redirectUri = entry.get("redirectUri", JsonValue.NULL).getString();
        String audience = browserLogin ? clientId : entry.get("audience", JsonValue.NULL).getString();

        if (isBlank(name) || isBlank(openIdConnectUrl)
                || (browserLogin && (isBlank(clientId) || isBlank(clientSecret) || isBlank(redirectUri)))) {
            continue;
        }

        JsonObject schemeExtras = JsonObject.EMPTY;
        if (!isBlank(audience)) {
            schemeExtras = schemeExtras.put("audience", audience);
        }
        JsonObject userProvisioning = entry.get("userProvisioning", JsonObject.EMPTY).getJsonObject();
        if (!userProvisioning.isEmpty()) {
            schemeExtras = schemeExtras.put("userProvisioning", userProvisioning.jsonValue());
        }
        JsonObject scheme = JsonObject.EMPTY.put("type", "openIdConnect").put("openIdConnectUrl", openIdConnectUrl);
        if (!schemeExtras.isEmpty()) {
            scheme = scheme.put(Processor.X_DCENTB, schemeExtras.jsonValue());
        }
        document = document.put(JsonArray.of("components", "securitySchemes", name), scheme.jsonValue());

        if (browserLogin) {
            document = document
                    .put(JsonArray.of(Processor.X_DCENTB, "oidc", name, "clientSecret"), clientSecret)
                    .put(JsonArray.of(Processor.X_DCENTB, "oidc", name, "redirectUri"), redirectUri);
            browserLoginNames = browserLoginNames.add(name);
        }
    }

    if (!browserLoginNames.isEmpty()) {
        document = document.put(JsonArray.of(Processor.X_DCENTB, "oidc", "browserLoginSchemes"), browserLoginNames.jsonValue());
    }
    return document;
}
```

Finally, in `public/dcentb/src/main/java/com/zuunr/dcentb/rest/controller/RequestHandlerConfig.java`,
dispatch is by pattern, not a fixed literal path, since the scheme name varies:

```java
} else if (isMethod("get") && path.matches("^/ui/login/[^/]+$")) {
    requestHandler = config.as(OidcLoginRedirectRequestHandler.class);
} else if (isMethod("get") && path.matches("^/ui/callback/[^/]+$")) {
    requestHandler = config.as(OidcCallbackRequestHandler.class);
} else if (isMethod("get") && "/ui/login".equals(path)) {
```

(keep it before the generic method-based dispatch, same as the existing `/ui/login` branches),
with the matching imports for `OidcLoginRedirectRequestHandler` and `OidcCallbackRequestHandler`.

---

## 11. Add the "Log in with ..." button(s)

In `public/dcentb/src/main/resources/templates/html-ui/login.ftlh`, one button per configured
browser-login scheme (the model's `oidcBrowserLoginSchemes` list, set by `LoginFormRenderer`):

```html
<#import "layout.ftlh" as layout>
<@layout.page title="Log in" isHtmx=false showLogout=false>
<h1>Log in</h1>
<#if errorMessage??>
<p class="error">${errorMessage}</p>
</#if>
<#list oidcBrowserLoginSchemes![] as scheme>
<p><a href="/ui/login/${scheme}?next=${next}"><button type="button">Log in with ${scheme}</button></a></p>
</#list>
<#if (oidcBrowserLoginSchemes![])?has_content><hr></#if>
<form method="post" action="/ui/login">
<input type="hidden" name="next" value="${next}">
<label>API key<br><input type="password" name="apiKey" autofocus required></label>
<p><button type="submit">Log in</button></p>
</form>
</@layout.page>
```

The existing api-key form is kept as a fallback login path; drop it if you want OIDC login to be
the only way in.

---

## 12. Configure the demo module

In `public/dcentb-students-demo/src/main/resources/application.properties`, add:

```properties
# OIDC browser login - one JSON array entry per externally configured security scheme. All of
# "name"/"openIdConnectUrl" plus (for "browserLogin": true) "clientId"/"clientSecret"/
# "redirectUri" must be set for a given entry to be wired up at all - see
# RequestHandlerProvider.applyExternalOidcSchemes. Never commit a client secret - set it via the
# AUTH0_CLIENT_SECRET environment variable instead.
dcentb.oidc.schemes-json=[{"name":"Auth0Session","openIdConnectUrl":"${AUTH0_OPEN_ID_CONNECT_URL:}","clientId":"${AUTH0_CLIENT_ID:}","clientSecret":"${AUTH0_CLIENT_SECRET:}","redirectUri":"http://localhost:8080/ui/callback/Auth0Session","browserLogin":true}]
```

---

## 13. A second, independent scheme: Entra ID On-Behalf-Of, with no browser login

This is the payoff of keeping the mechanism generic: a completely independent OIDC issuer
(Entra ID), serving a completely different purpose (verifying access tokens obtained by a
confidential-client middle tier via the On-Behalf-Of flow, not browser login), needs **zero new
Java** - just one more checked-in security scheme, because none of its fields are secret:

```json
"EntraOBO": {
  "openIdConnectUrl": "https://login.microsoftonline.com/{tenant-id}/v2.0/.well-known/openid-configuration",
  "type": "openIdConnect",
  "x-dcentb": {
    "audience": "{students-api-b-client-id}",
    "userProvisioning": {
      "collection": "oidc-users",
      "claim": "oid"
    }
  }
}
```

A tenant ID and a client ID are not secrets - Entra publishes them as public values (unlike a
client secret) - so this can simply live in `students-demo.openapi.json`, exactly like the
existing Auth0 machine-to-machine scheme already does, with no deployment-config plumbing at
all. Note `audience` here is the bare Application (client) ID GUID, *not* `api://{client-id}` -
confirmed against a real token: Entra's v2.0 endpoint puts the bare GUID in `aud` for a token
issued under an app's default `api://{client-id}` App ID URI, even though the *scope* requested
when acquiring that token correctly uses the `api://` form (see `students-web-a/README.md`).
`claim: "oid"` means `JwtAuthenticator` looks up the caller's immutable Entra object ID against
the same `oidc-users` collection `Auth0Session`'s `email` claim already uses - see step 9 for
granting a given `oid` its permissions via `oidcUserGeneration`.

The actual OBO exchange - a confidential-client app (`students-web-A`, `public/students-web-a`)
trading a token issued for itself for a new token for `students-api-B`, using Microsoft's
`grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer` + `requested_token_use=on_behalf_of`
grant - happens entirely outside `dcentb`. `dcentb`'s only job, via this scheme, is to verify the
resulting access token exactly like it verifies any other Bearer JWT: `iss`/`aud`/signature, then
(optionally) a permissions lookup. See `public/students-web-a/README.md` for that middle tier.

---

## 14. Run it locally on localhost:8080

1. Start MongoDB as a single-node replica set on `localhost:27017` (see
   `public/dcentb-students-demo/README.md` for the docker setup - unchanged by this tutorial).
2. Export the values from step 1 (the `/.well-known/openid-configuration` discovery URL, your
   browser Application's Client ID, and its Client Secret):
   ```bash
   export AUTH0_OPEN_ID_CONNECT_URL="https://your-tenant.eu.auth0.com/.well-known/openid-configuration"
   export AUTH0_CLIENT_ID="your-browser-app-client-id"
   export AUTH0_CLIENT_SECRET="your-browser-app-client-secret"
   ```
3. Build and run:
   ```bash
   mvn -f ../pom.xml install -pl dcentb -am
   mvn package
   java -jar target/dcentb-students-demo-1.0-SNAPSHOT.jar
   ```
4. Open `http://localhost:8080/ui` in a browser. You're not authenticated yet, so
   `HtmlRenderingProcessor` redirects you to `/ui/login`.
5. Click **Log in with Auth0Session** → you land on Auth0's Universal Login → log in → Auth0
   redirects back to `http://localhost:8080/ui/callback/Auth0Session?code=...&state=...` → the
   callback exchanges the code, verifies the ID token, sets the session cookie, and redirects to
   `/ui`.
6. You should now see the dashboard listing the `students` and `teachers` collections (from
   step 3's `x-ui` additions).
7. `/students` and `/teachers` as JSON API calls (`curl`, Postman, no `Accept: text/html`) are
   completely unaffected by any of this - same as before. A caller presenting an Entra-OBO access
   token works the same way, via the `EntraOBO` scheme, with no browser involved at all.

---

## 15. Troubleshooting

- **Provider shows "Callback URL mismatch"**: the Allowed Callback URLs in that provider's own
  application settings must exactly match the scheme's `redirectUri` (protocol, host, port,
  path - no trailing slash difference, and it now includes the scheme name, e.g.
  `/ui/callback/Auth0Session`).
- **`/ui/callback/{scheme}` shows "ID token could not be verified"**: almost always an audience
  mismatch - double-check that scheme's `x-dcentb.audience` in the OpenAPI document is the
  browser Application's **Client ID**, not the API identifier used by a separate
  machine-to-machine scheme.
- **"invalid or expired login attempt" on callback**: the `dcentb-oidc-state`/`-verifier`/`-next`
  cookies didn't round-trip - check nothing between your browser and `localhost:8080` is stripping
  cookies, and that you didn't take more than 5 minutes (`Max-Age=300`) between redirect and
  callback.
- **Cookies never get set at all**: the cookies use `Secure`, which requires a secure context.
  Modern Chrome/Firefox treat `http://localhost` as secure for this purpose (same as the existing
  api-key login already relies on); if you're testing through some other hostname/proxy, you'll
  need HTTPS or to drop `Secure` for local-only testing.
- **JWT signature/expiry errors**: check your system clock - JWT `exp`/`iat` validation is
  sensitive to clock skew.

---

## 16. Production caveats (out of scope for "make it work locally", but worth knowing)

- The session cookie's lifetime is whatever the issuer issued the ID token for - there's no
  refresh token in this flow, so sessions expire silently with no renewal. Fine for a demo; add a
  refresh flow before relying on this for anything long-lived.
- CSRF protection on the login flow itself relies on OAuth's own `state` parameter; it does not
  protect any other state-changing forms in the UI.
- If you want logging out of dcentb to also end a provider's own SSO session, have
  `LogoutProcessor` redirect through that provider's own logout endpoint instead of straight to
  `/ui/login` - not implemented here, since it changes existing, working logout behavior.
- Every additional trusted issuer is an additional thing that must be independently reasoned
  about for audience-confusion attacks (a token legitimately issued for a different audience
  being replayed against a scheme that forgot to check `aud`). `JwtAuthenticator`'s `audience`
  check defends against this per scheme; it's still worth a second look any time you add one.
