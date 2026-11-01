# Tutorial: Auth0 browser login for dcentb-students-demo

This is a step-by-step guide for adding real Auth0-based login to the HTMX/FreeMarker web UI
of `dcentb-students-demo`, running locally on `http://localhost:8080`.

## 0. Where things stand today

- `dcentb-students-demo` (`public/dcentb-students-demo`) is a thin OpenAPI document on top of
  the generic `dcentb` framework (`public/dcentb`). All HTTP handling, auth, and HTML rendering
  live in `dcentb`; the demo module contributes zero framework code.
- `dcentb` already has a complete cookie-based browser login flow (`GET/POST /ui/login`,
  `POST /ui/logout`), but it's **API-key only** (`templates/html-ui/login.ftlh` → `ApiKeyAuthenticator`).
  See `docs/html-ui-rendering-design.md` section 8 for the existing design.
- `dcentb` already verifies **Auth0-issued Bearer JWTs for machine-to-machine API calls**
  (`JwtAuthenticator`, OIDC discovery + JWKS) - that part needs no new code and is already
  configured in `students-demo.openapi.json`'s `Auth0` security scheme.
- What's missing, and what this tutorial adds, is a **browser redirect login** - clicking "Log
  in with Auth0" on `/ui/login`, authenticating at Auth0's Universal Login, and landing back on
  `/ui` with a session.

This tutorial builds that by extending the existing patterns (same cookie name, same
"reuse the Authenticator, don't duplicate its logic" idiom used for the api-key form), not by
introducing a new framework (no Spring Security, no Auth0 SDK - the codebase already avoids
both, using plain `java.net.http.HttpClient` for the one OIDC discovery/token call it needs).

**Security note before you start:** `public/dcentb/oidc-example.readme` contains what look like
real Auth0 `client_id`/`client_secret`/JWT values for tenant `2xx.eu.auth0.com`. If that tenant is
real and not a disposable test tenant, rotate those credentials before going further, and don't
reuse them in anything you publish. This tutorial uses placeholders throughout.

---

## 1. Create the Auth0 application

In the Auth0 dashboard:

1. Create a new Application of type **Regular Web Application** (not SPA - the token exchange
   here happens server-side, using a confidential client with a client secret).
2. Note down **Domain** (e.g. `your-tenant.eu.auth0.com`), **Client ID**, and **Client Secret**.
3. Under Application Settings, set:
   - **Allowed Callback URLs**: `http://localhost:8080/ui/callback`
   - **Allowed Logout URLs**: `http://localhost:8080/ui/login`
   - **Allowed Web Origins**: `http://localhost:8080`
4. Leave the existing machine-to-machine Auth0 Application/API (used today for the `Auth0`
   security scheme's `audience`) untouched - this is a second, separate Auth0 Application, used
   only for the browser login.

### Enabling "Log in with Google"

Everything from step 2 onward talks to Auth0's `/authorize` and `/oauth/token` endpoints only -
dcentb never talks to Google directly, and the ID token it ends up verifying is always
Auth0-issued (`iss` = your Auth0 tenant, `aud` = your Auth0 Client ID) regardless of which
identity provider the user picked on Auth0's hosted login page. So "log in with Google" is purely
an Auth0 dashboard setting, with **no code or OpenAPI changes** beyond what this tutorial already
has you do:

1. In the Auth0 dashboard, go to **Authentication → Social** and enable the **Google** connection
   (Auth0 provides Google OAuth development keys for testing immediately; for anything beyond
   testing, supply your own Google OAuth Client ID/Secret there instead).
2. On that connection's settings, under **Applications**, make sure the Regular Web Application
   you created in step 1 is enabled for it.
3. That's it - Auth0's Universal Login page (what `/ui/login/auth0` redirects to) will now show a
   "Continue with Google" button automatically, alongside/instead of username-password, depending
   on how you configure the connection.

If you'd rather skip Auth0's hosted login page's provider picker entirely and send the user
straight to Google, append `&connection=google-oauth2` to the `authorizeUrl` built in
`Auth0LoginRedirectProcessor` (step 6) - Auth0 forwards the user straight to Google's consent
screen instead of showing its own login page first. Not needed if Universal Login showing a
"Continue with Google" option is enough.

---

## 2. A second OIDC security scheme for the browser session - configured, not checked in

An Auth0 **ID token** (issued via the browser login) has `aud` = the Application's Client ID.
An Auth0 **access token** (issued via the existing machine-to-machine flow) has `aud` = the API
identifier (`https://api201.com` today). These are different tokens with different audiences, so
they need two separate `openIdConnect` security schemes - `JwtAuthenticator` already validates
`aud` per-scheme.

Important: `AuthenticationProcessor` builds (and OIDC-discovery-fetches) a `JwtAuthenticator` for
*every* declared scheme the moment any protected operation is first hit - not lazily per scheme.
A second scheme checked straight into `students-demo.openapi.json` with a placeholder domain
would break every authenticated request the instant it's declared. So instead of hand-editing the
OpenAPI document, `RequestHandlerProvider.applyExternalAuth0Config` injects `Auth0Session` into
`components.securitySchemes` dynamically at startup - and only when it's fully configured (see
step 10/12), the same way the Mongo connection string is merged in rather than checked in. With
nothing configured, the scheme simply doesn't exist and nothing changes for any existing
deployment or test.

No operation in `students-demo.openapi.json` overrides `x-dcentb.accessControl.securitySchemes`
today, so `AuthenticationProcessor` already tries *every* declared scheme as an OR-alternative on
every endpoint (and on `/ui`, via `CollectionsIndexRequestHandler`). Once injected, `Auth0Session`
is tried automatically everywhere alongside `ApiKeyAuth`, `Auth0`, and `SelfIssuedJwt` - no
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

/** PKCE (RFC 7636) code_verifier/code_challenge and OAuth "state" generation for the Auth0 Authorization Code flow. */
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

## 5. Add the Auth0 browser-login config reader

New file `public/dcentb/src/main/java/com/zuunr/dcentb/rest/html/Auth0BrowserLoginConfig.java`.
It reads the `Auth0Session` scheme's `openIdConnectUrl` and `audience` (= client ID), resolves
`authorization_endpoint`/`token_endpoint` from the same OIDC discovery document `JwtAuthenticator`
already fetches, and reads the client secret and redirect URI from deployment config (step 7 -
the client secret must never live in the checked-in OpenAPI document):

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
 * Reads the "Auth0Session" security scheme plus the "x-dcentb.auth0" deployment config
 * (clientSecret, redirectUri - see RequestHandlerProvider.applyExternalAuth0Config) and
 * resolves the Auth0 tenant's authorization/token endpoints via OIDC discovery - see
 * auth0-browser-login-tutorial.md.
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

    public String authorizationEndpoint() { return authorizationEndpoint; }
    public String tokenEndpoint() { return tokenEndpoint; }
    public String clientId() { return clientId; }
    public String clientSecret() { return clientSecret; }
    public String redirectUri() { return redirectUri; }
}
```

(This duplicates `JwtAuthenticator`'s small `fetchDiscoveryDocument` helper rather than factoring
it out - two ~12-line copies of a stable, trivial HTTP call is clearer here than introducing a
shared utility class for a single caller.)

---

## 6. Add the login-redirect handler (`GET /ui/login/auth0`)

This starts the flow: generate `state` + PKCE `code_verifier`, stash them (plus the original
`next` target) in short-lived cookies scoped to `/ui/callback` only, then redirect to Auth0.

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/html/Auth0LoginRedirectProcessor.java`:

```java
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
 * cookies scoped to "/ui/callback" - never the long-lived session cookie.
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
```

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/requesthandler/html/Auth0LoginRedirectRequestHandler.java`:

```java
package com.zuunr.dcentb.rest.requesthandler.html;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.html.Auth0LoginRedirectProcessor;
import com.zuunr.json.JsonValue;

/** "GET /ui/login/auth0" - no AuthenticationProcessor: must be reachable with no credential, like /ui/login. */
public class Auth0LoginRedirectRequestHandler extends RequestHandlerBase {

    private final Processor[] processors;

    public Auth0LoginRedirectRequestHandler(JsonValue config) {
        super(config);
        processors = new Processor[]{config.as(Auth0LoginRedirectProcessor.class)};
    }

    @Override
    public Processor[] getProcessors() {
        return processors;
    }
}
```

---

## 7. Add the callback handler (`GET /ui/callback`)

This exchanges the authorization code for tokens, verifies the ID token by **reusing
`JwtAuthenticator`** (constructed for the `Auth0Session` scheme, so the audience check is exactly
"does `aud` equal our client ID" per the OIDC spec), and - on success - carries that raw, verified
ID token as the session cookie, the same "trust the same credential, just over a cookie instead of
a header" shape `LoginSubmitProcessor` already uses for the api-key form.

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/html/Auth0CallbackProcessor.java`:

```java
package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.Auth0BrowserLoginConfig;
import com.zuunr.dcentb.rest.html.CookieHeaderParser;
import com.zuunr.dcentb.rest.html.FreemarkerRenderer;
import com.zuunr.dcentb.rest.html.NextParam;
import com.zuunr.dcentb.rest.html.QueryString;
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

/** "GET /ui/callback" - Auth0's Authorization Code redirect target. See auth0-browser-login-tutorial.md. */
public class Auth0CallbackProcessor extends Processor {

    private final Auth0BrowserLoginConfig auth0Config;
    private final JwtAuthenticator idTokenVerifier;
    private FreemarkerRenderer renderer;

    public Auth0CallbackProcessor(JsonValue config) {
        super(config);
        this.auth0Config = config.as(Auth0BrowserLoginConfig.class);
        JsonObject auth0SessionScheme = config.getJsonObject()
                .get("components", JsonObject.EMPTY).getJsonObject()
                .get("securitySchemes", JsonObject.EMPTY).getJsonObject()
                .get("Auth0Session", JsonObject.EMPTY).getJsonObject();
        this.idTokenVerifier = auth0SessionScheme.jsonValue().as(JwtAuthenticator.class);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        JsonObject requestHeaders = request.get("headers", JsonObject.EMPTY).getJsonObject();
        JsonObject cookies = CookieHeaderParser.parse(requestHeaders);
        JsonObject query = QueryString.parse(request.get("uri", JsonValue.NULL).getString());

        String expectedState = cookies.get("dcentb-auth0-state", JsonValue.NULL).getString();
        String actualState = query.get("state", JsonValue.NULL).getString();
        String code = query.get("code", JsonValue.NULL).getString();
        String codeVerifier = cookies.get("dcentb-auth0-verifier", JsonValue.NULL).getString();
        String next = cookies.get("dcentb-auth0-next", JsonValue.NULL).getString();
        String safeNext = NextParam.isSafeRedirectTarget(next) ? next : "/ui";

        if (code == null || expectedState == null || !expectedState.equals(actualState)) {
            return errorPage(requestContext, "Login failed: invalid or expired login attempt. Please try again.");
        }

        JsonObject tokenResponse = exchangeCodeForTokens(code, codeVerifier);
        String idToken = tokenResponse.get("id_token", JsonValue.NULL).getString();
        if (idToken == null) {
            return errorPage(requestContext, "Login failed: Auth0 did not return an ID token.");
        }

        JsonObject syntheticRequest = request.put(JsonArray.of("headers", "authorization"), JsonArray.of("Bearer " + idToken));
        JsonObject verification = idTokenVerifier.process(JsonObject.EMPTY.put(REQUEST, syntheticRequest));
        if (verification.get(RESPONSE) != null) {
            return errorPage(requestContext, "Login failed: Auth0 ID token could not be verified.");
        }

        JsonObject headers = JsonObject.EMPTY
                .put("location", JsonArray.of(safeNext))
                .put("set-cookie", JsonArray.of(
                        SessionCookie.NAME + "=" + idToken + "; HttpOnly; Secure; SameSite=Lax; Path=/",
                        clearTxnCookie("dcentb-auth0-state"),
                        clearTxnCookie("dcentb-auth0-verifier"),
                        clearTxnCookie("dcentb-auth0-next")));
        return requestContext
                .put(UNRESTRICTED_ACCESS, true)
                .put(HTML_ALREADY_RENDERED, true)
                .put(RESPONSE, JsonObject.EMPTY.put("status", 303).put("headers", headers));
    }

    private JsonObject exchangeCodeForTokens(String code, String codeVerifier) {
        String form = "grant_type=authorization_code"
                + "&client_id=" + encode(auth0Config.clientId())
                + "&client_secret=" + encode(auth0Config.clientSecret())
                + "&code=" + encode(code)
                + "&code_verifier=" + encode(codeVerifier == null ? "" : codeVerifier)
                + "&redirect_uri=" + encode(auth0Config.redirectUri());

        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder(URI.create(auth0Config.tokenEndpoint()))
                    .header("content-type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Auth0 token exchange failed: HTTP " + response.statusCode() + " " + response.body());
            }
            return JsonValueFactory.create(response.body()).getJsonObject();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("Auth0 token exchange failed", e);
        }
    }

    private static String clearTxnCookie(String name) {
        return name + "=; HttpOnly; Secure; SameSite=Lax; Path=/ui/callback; Max-Age=0";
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

`public/dcentb/src/main/java/com/zuunr/dcentb/rest/requesthandler/html/Auth0CallbackRequestHandler.java`:

```java
package com.zuunr.dcentb.rest.requesthandler.html;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.html.Auth0CallbackProcessor;
import com.zuunr.json.JsonValue;

/** "GET /ui/callback" - no AuthenticationProcessor: the caller has no session yet. */
public class Auth0CallbackRequestHandler extends RequestHandlerBase {

    private final Processor[] processors;

    public Auth0CallbackRequestHandler(JsonValue config) {
        super(config);
        processors = new Processor[]{config.as(Auth0CallbackProcessor.class)};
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
requests (not just the callback itself), `JwtAuthenticator` needs the same cookie fallback
`ApiKeyAuthenticator` already has - consulted only when there's no `Authorization` header **and**
the request negotiated HTML, so JSON/API behavior (including the existing M2M `Auth0` scheme) is
unaffected:

In `public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/accesscontrol/JwtAuthenticator.java`,
add three imports:

```java
import com.zuunr.dcentb.rest.html.ContentNegotiation;
import com.zuunr.dcentb.rest.html.CookieHeaderParser;
import com.zuunr.dcentb.rest.html.SessionCookie;
```

and change the start of `process`:

```java
@Override
public JsonObject process(JsonObject requestContext) {
    JsonObject request = requestContext.get(REQUEST).getJsonObject();
    JsonObject requestHeaders = request.get("headers", JsonObject.EMPTY).getJsonObject();
    String token = BearerTokenExtractor.extract(request);

    if ((token == null || token.isEmpty()) && ContentNegotiation.wantsHtml(requestHeaders)) {
        String cookieValue = CookieHeaderParser.parse(requestHeaders).get(SessionCookie.NAME, JsonValue.NULL).getString();
        token = cookieValue == null ? "" : cookieValue;
    }

    if (token == null || token.isEmpty()) {
        return requestContext.put(RESPONSE, JsonObject.EMPTY.put("status", 401).put("message", "Missing bearer token"));
    }
    // ...unchanged from here
```

This is safe for the existing `Auth0` (M2M) scheme instance too: a cookie-carried ID token has
`aud` = client ID, so it will simply fail that scheme's own `aud` check (expecting
`https://api201.com`) and `AuthenticationProcessor` moves on to try `Auth0Session` next, which
succeeds.

---

## 9. Provision permissions for Google/Auth0-authenticated users

A verified JWT only proves *identity* - whatever claims Auth0 (or Google, federated through it)
put in it. It says nothing about this app's own permissions/`userId`, because those are dcentb's
data, not a third-party issuer's. So logging in with Auth0 alone gets you authenticated but, with
nothing else, with zero permissions - every operation's `PreOperationAccessController` matches a
caller's `authenticatedUser.permissions` array against that operation's declared
`permissionSchemas` by exact string match, and an empty array matches nothing, which means 403 on
everything.

The fix follows the exact same shape `ApiKeyProvisioner` already uses for api-keys: a Mongo
collection holding `{userId, permissions, ...}` per person, provisioned declaratively from the
OpenAPI document, looked up at authentication time. The only difference is *what* identifies the
person - an api-key is a secret dcentb itself generates, but a human's email address is already
known to whoever administers the app, so entries are upserted by that value instead of a freshly
minted credential.

### How the lookup works

`JwtAuthenticator` now supports an optional `userProvisioning` block on an `openIdConnect` scheme:

```json
"Auth0Session": {
  "type": "openIdConnect",
  "openIdConnectUrl": "...",
  "x-dcentb": {
    "audience": "...",
    "userProvisioning": { "collection": "auth0-users", "claim": "email" }
  }
}
```

When configured, after verifying the token's signature, `JwtAuthenticator` takes the `email`
claim (requested via `scope=openid profile email` in step 6) and looks it up as `_id` in the
`auth0-users` collection. The **matched document - not the raw token claims - becomes
`authenticatedUser`**, exactly as `ApiKeyAuthenticator`'s `authenticatedUser` is the matched
`api-keys` document, not the api-key string itself:

- Match found → `authenticatedUser` = that document (minus `_id`), so its `permissions`/`userId`
  flow into `PreOperationAccessController` exactly like an api-key-authenticated caller's do.
- No match → `403 "Authenticated, but not provisioned in 'auth0-users'. Contact an
  administrator."` - deliberately 403, not 401: the token is valid and the identity is known,
  what's missing is dcentb's own authorization record for it.
- `email` claim missing from the token → `403` with a message saying so (shouldn't happen given
  the `scope` requested in step 6, but Auth0 config can always omit a claim).

Without `userProvisioning` configured, behavior is unchanged - `authenticatedUser` is the raw
token claims, exactly as the existing machine-to-machine `Auth0` scheme already relies on. The
dynamically-injected `Auth0Session` scheme (step 10) sets `userProvisioning` to
`{"collection": "auth0-users", "claim": "email"}` by default, so this is on automatically for the
browser login flow and untouched everywhere else.

This required one more small, backward-compatible change: `AuthenticationProcessor` previously
handed `JwtAuthenticator` only the bare security-scheme object, with no access to
`x-dcentb.mongodb` (needed for the Mongo lookup). It now merges that in - mirroring how the
`apiKey`/`http`+`bearer` branches already merge in their own extra config - in
`AuthenticationProcessor.buildAuthenticator`:

```java
} else if ("openIdConnect".equals(type)) {
    JsonObject mongoConfig = config.getJsonObject().get(X_DCENTB, JsonObject.EMPTY).getJsonObject().get("mongodb", JsonObject.EMPTY).getJsonObject();
    return scheme.put(JsonArray.of(X_DCENTB, "mongodb"), mongoConfig.jsonValue()).jsonValue().as(JwtAuthenticator.class);
}
```

### The provisioner

New file `public/dcentb/src/main/java/com/zuunr/dcentb/rest/processor/accesscontrol/Auth0UserProvisioner.java`:

```java
package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.mongodb.MongoJsonDB;

/**
 * Provisions the collection JwtAuthenticator's userProvisioning lookup reads from (default
 * "auth0-users") from the OpenAPI document's "x-dcentb.auth0UserGeneration" array - lets an
 * admin grant a Google/Auth0 login's permissions declaratively, the same way ApiKeyProvisioner
 * provisions api-keys from "apiKeyGeneration". Unlike an api-key, "email" isn't a secret dcentb
 * generates - it's the admin-known identity the authenticated ID token's "email" claim gets
 * looked up by - so entries are upserted by that value (idempotent, and pick up edits on every
 * restart) instead of a freshly minted credential.
 */
public class Auth0UserProvisioner {

    public static final String DEFAULT_COLLECTION = "auth0-users";

    public void provision(JsonObject openApiDocument) {
        JsonValue entriesValue = openApiDocument.get(JsonArray.of("x-dcentb", "auth0UserGeneration"));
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
        String collection = xDcentb.get("auth0", JsonObject.EMPTY).get("userCollection", DEFAULT_COLLECTION).getString();

        for (int i = 0; i < entries.size(); i++) {
            provisionEntry(entries.get(i).getJsonObject(), mongoJsonDB, collection);
        }
    }

    private void provisionEntry(JsonObject entry, MongoJsonDB mongoJsonDB, String collection) {
        String email = entry.get("email").getString();

        JsonObject query = JsonObject.EMPTY.put("_id", JsonArray.of(JsonObject.EMPTY.put("$eq", email)));
        JsonObject update = JsonObject.EMPTY.put("$set", entry);
        JsonObject command = JsonObject.EMPTY.put("findAndModify", JsonObject.EMPTY
                .put("collection", collection)
                .put("query", query)
                .put("update", update)
                .put("upsert", true));

        mongoJsonDB.runCommand(command);
        System.out.println("[dcentb] auth0 user provisioned  email=" + email
                + "  permissions=" + entry.get("permissions", JsonArray.EMPTY));
    }
}
```

Wired alongside the other two provisioners in `RequestHandlerProvider`'s constructor:

```java
new ApiKeyProvisioner().provision(effectiveDocument);
new JwtSecretProvisioner().provision(effectiveDocument);
new Auth0UserProvisioner().provision(effectiveDocument);
```

### Granting yourself (or anyone else) permissions

In `public/dcentb-students-demo/src/main/resources/students-demo.openapi.json`, under the
top-level `"x-dcentb"` object (next to the existing `"apiKeyGeneration"`), add an
`"auth0UserGeneration"` entry for each person you want to grant access to - using the real email
address of the Google account they'll log in with:

```json
"auth0UserGeneration": [
  {
    "email": "you@example.com",
    "userId": "admin-google-1",
    "permissions": ["admin"]
  },
  {
    "email": "a.teacher@example.com",
    "userId": "teacher-A",
    "permissions": ["teacher"],
    "teacherId": "teacher-A"
  }
]
```

The permission *names* (`"admin"`/`"teacher"`/`"student"`) must be exactly the same strings
already declared in `x-dcentb.collections.<collection>.permissions.*` and each operation's
`x-dcentb.accessControl.permissionSchemas.*` - `PreOperationAccessController` does plain string
lookups, nothing fuzzy. `teacherId`/`studentId` (whatever a given permission's schema expects via
a `$data: "/authenticatedUser/userId"` or `/authenticatedUser/teacherId"` pointer) go in the same
entry alongside `permissions`.

Restart the app and these get upserted into the `auth0-users` collection automatically (see the
`[dcentb] auth0 user provisioned ...` log line). For a one-off change without a restart, you can
also edit the collection directly, e.g. via `mongosh`:

```js
use students-demo
db["auth0-users"].updateOne(
  { _id: "you@example.com" },
  { $set: { userId: "admin-google-1", permissions: ["admin"] } },
  { upsert: true }
)
```

The repo's committed `students-demo.openapi.json` ships `"auth0UserGeneration": []` (empty) -
deliberately no fake placeholder email - so nothing gets auto-provisioned until you add your own
entry with your real address.

---

## 10. Register the new routes

In `public/dcentb/src/main/java/com/zuunr/dcentb/rest/controller/RequestHandlerProvider.java`:

```java
private static final String[] HTML_UI_PATHS = {"/ui", "/ui/login", "/ui/login/auth0", "/ui/callback", "/ui/logout"};
```

and in `withHtmlUiPaths`, add the two new synthetic paths next to the existing ones:

```java
paths = paths
        .put("/ui", JsonObject.EMPTY.put("get", dashboardOperation.jsonValue()))
        .put("/ui/login", JsonObject.EMPTY
                .put("get", JsonObject.EMPTY.put("summary", "Log in").jsonValue())
                .put("post", JsonObject.EMPTY.put("summary", "Log in").jsonValue()))
        .put("/ui/login/auth0", JsonObject.EMPTY
                .put("get", JsonObject.EMPTY.put("summary", "Log in with Auth0").jsonValue()))
        .put("/ui/callback", JsonObject.EMPTY
                .put("get", JsonObject.EMPTY.put("summary", "Auth0 login callback").jsonValue()))
        .put("/ui/logout", JsonObject.EMPTY.put("post", JsonObject.EMPTY.put("summary", "Log out").jsonValue()));
```

Then thread the Auth0 config through the same way the Mongo connection string already is - as
externally-supplied deployment config, merged into the document, never checked into the OpenAPI
JSON itself. Unlike Mongo config, this one also has to add a whole new security scheme (not just
fill in a value an existing scheme already declares) - see step 2 for why that has to happen here
rather than by hand-editing the document:

```java
@Autowired
public RequestHandlerProvider(
        @Value("${dcentb.openapi.file:classpath:demo.openapi.json}") Resource resource,
        @Value("${dcentb.mongodb.connection:mongodb://admin:adminpassword@localhost:27017/?authSource=admin}") String mongodbConnectionString,
        @Value("${dcentb.mongodb.db:}") String databaseName,
        @Value("${dcentb.auth0.open-id-connect-url:}") String auth0OpenIdConnectUrl,
        @Value("${dcentb.auth0.client-id:}") String auth0ClientId,
        @Value("${dcentb.auth0.client-secret:}") String auth0ClientSecret,
        @Value("${dcentb.auth0.redirect-uri:http://localhost:8080/ui/callback}") String auth0RedirectUri
) throws IOException {
    this(
            JsonValueFactory.create(new String(resource.getInputStream().readAllBytes())).getJsonObject(),
            JsonObject.EMPTY.put("connection", mongodbConnectionString).put("db", databaseName),
            JsonObject.EMPTY
                    .put("openIdConnectUrl", auth0OpenIdConnectUrl)
                    .put("clientId", auth0ClientId)
                    .put("clientSecret", auth0ClientSecret)
                    .put("redirectUri", auth0RedirectUri)
    );
}

public RequestHandlerProvider(JsonObject openApiDocument) {
    this(openApiDocument, JsonObject.EMPTY, JsonObject.EMPTY);
}

public RequestHandlerProvider(JsonObject openApiDocument, JsonObject mongoDbConfig) {
    this(openApiDocument, mongoDbConfig, JsonObject.EMPTY);
}

public RequestHandlerProvider(JsonObject openApiDocument, JsonObject mongoDbConfig, JsonObject auth0Config) {
    JsonObject configuredDocument = applyExternalMongoConfig(openApiDocument, mongoDbConfig);
    configuredDocument = applyExternalAuth0Config(configuredDocument, auth0Config);
    JsonObject effectiveDocument = configuredDocument.as(EffectiveOpenApiDoc.class).getJsonValue().getJsonObject();
    effectiveDocument = withHtmlUiPaths(effectiveDocument);
    effectiveDocument = effectiveDocument.as(EffectiveXUi.class).getJsonValue().getJsonObject();
    new ApiKeyProvisioner().provision(effectiveDocument);
    new JwtSecretProvisioner().provision(effectiveDocument);
    pathConfigMapper = setupPathConfigMapper(effectiveDocument);
}

/**
 * Auth0 browser login - the "Auth0Session" security scheme itself - is only added at all when
 * it's fully configured, so every existing deployment/test that doesn't set these properties is
 * completely unaffected. This matters beyond "unused code": every declared openIdConnect scheme
 * gets a live OIDC discovery fetch the moment AuthenticationProcessor is built for any protected
 * operation, so a half-configured scheme checked into the document would break every
 * authenticated request, not just Auth0 login.
 */
private static JsonObject applyExternalAuth0Config(JsonObject openApiDocument, JsonObject auth0Config) {
    String openIdConnectUrl = auth0Config.get("openIdConnectUrl", JsonValue.NULL).getString();
    String clientId = auth0Config.get("clientId", JsonValue.NULL).getString();
    String clientSecret = auth0Config.get("clientSecret", JsonValue.NULL).getString();
    if (isBlank(openIdConnectUrl) || isBlank(clientId) || isBlank(clientSecret)) {
        return openApiDocument;
    }
    String redirectUri = auth0Config.get("redirectUri", JsonValue.NULL).getString();

    JsonObject auth0SessionScheme = JsonObject.EMPTY
            .put("type", "openIdConnect")
            .put("openIdConnectUrl", openIdConnectUrl)
            .put(Processor.X_DCENTB, JsonObject.EMPTY.put("audience", clientId));

    return openApiDocument
            .put(JsonArray.of("components", "securitySchemes", "Auth0Session"), auth0SessionScheme.jsonValue())
            .put(JsonArray.of(Processor.X_DCENTB, "auth0", "clientSecret"), clientSecret)
            .put(JsonArray.of(Processor.X_DCENTB, "auth0", "redirectUri"), redirectUri);
}

private static boolean isBlank(String value) {
    return value == null || value.isBlank();
}
```

The two-arg and one-arg constructors keep working unchanged (existing tests construct
`RequestHandlerProvider` directly), now delegating with an empty Auth0 config - and because
`applyExternalAuth0Config` requires all three of `openIdConnectUrl`/`clientId`/`clientSecret`
before touching the document at all, those existing tests see exactly the same
`components.securitySchemes` they always did.

Finally, in `public/dcentb/src/main/java/com/zuunr/dcentb/rest/controller/RequestHandlerConfig.java`,
add the two new dispatch branches next to the other `/ui/*` ones:

```java
} else if (isMethod("get") && "/ui/login/auth0".equals(path)) {
    requestHandler = config.as(Auth0LoginRedirectRequestHandler.class);
} else if (isMethod("get") && "/ui/callback".equals(path)) {
    requestHandler = config.as(Auth0CallbackRequestHandler.class);
} else if (isMethod("get") && "/ui/login".equals(path)) {
```

(keep it before the generic method-based dispatch, same as the existing `/ui/login` branches),
with the matching imports for `Auth0LoginRedirectRequestHandler` and `Auth0CallbackRequestHandler`.

---

## 11. Add the "Log in with Auth0" button

In `public/dcentb/src/main/resources/templates/html-ui/login.ftlh`:

```html
<#import "layout.ftlh" as layout>
<@layout.page title="Log in" isHtmx=false>
<h1>Log in</h1>
<#if errorMessage??>
<p class="error">${errorMessage}</p>
</#if>
<p><a href="/ui/login/auth0?next=${next}"><button type="button">Log in with Auth0</button></a></p>
<hr>
<form method="post" action="/ui/login">
<input type="hidden" name="next" value="${next}">
<label>API key<br><input type="password" name="apiKey" autofocus required></label>
<p><button type="submit">Log in</button></p>
</form>
</@layout.page>
```

The existing api-key form is kept as a fallback login path; drop it if you want Auth0 to be the
only way in.

---

## 12. Configure the demo module

In `public/dcentb-students-demo/src/main/resources/application.properties`, add:

```properties
# Auth0 browser login (public/dcentb/docs/auth0-browser-login-tutorial.md). All four must be set
# for the "Auth0Session" security scheme to be wired up at all - see
# RequestHandlerProvider.applyExternalAuth0Config. Never commit the client secret - set it via
# the AUTH0_CLIENT_SECRET environment variable instead.
dcentb.auth0.open-id-connect-url=${AUTH0_OPEN_ID_CONNECT_URL:}
dcentb.auth0.client-id=${AUTH0_CLIENT_ID:}
dcentb.auth0.client-secret=${AUTH0_CLIENT_SECRET:}
dcentb.auth0.redirect-uri=http://localhost:8080/ui/callback
```

---

## 13. Run it locally on localhost:8080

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
5. Click **Log in with Auth0** → you land on Auth0's Universal Login → log in → Auth0 redirects
   back to `http://localhost:8080/ui/callback?code=...&state=...` → the callback exchanges the
   code, verifies the ID token, sets the session cookie, and redirects to `/ui`.
6. You should now see the dashboard listing the `students` and `teachers` collections (from
   step 3's `x-ui` additions).
7. `/students` and `/teachers` as JSON API calls (`curl`, Postman, no `Accept: text/html`) are
   completely unaffected by any of this - same as before.

---

## 14. Troubleshooting

- **Auth0 shows "Callback URL mismatch"**: the Allowed Callback URLs in the Auth0 Application
  settings must exactly match `dcentb.auth0.redirect-uri` (protocol, host, port, path - no
  trailing slash difference).
- **`/ui/callback` shows "Auth0 ID token could not be verified"**: almost always an audience
  mismatch - double-check `Auth0Session`'s `x-dcentb.audience` in the OpenAPI document is the
  browser Application's **Client ID**, not the API identifier used by the separate `Auth0` (M2M)
  scheme.
- **"invalid or expired login attempt" on callback**: the `dcentb-auth0-state`/`-verifier`/`-next`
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

## 15. Production caveats (out of scope for "make it work locally", but worth knowing)

- The session cookie's lifetime is whatever Auth0 issued the ID token for - there's no refresh
  token in this flow, so sessions expire silently with no renewal. Fine for a demo; add a refresh
  flow before relying on this for anything long-lived.
- CSRF protection on the login flow itself relies on OAuth's own `state` parameter; it does not
  protect any other state-changing forms in the UI.
- If you want logging out of dcentb to also end the Auth0 SSO session, have `LogoutProcessor`
  redirect through Auth0's `/v2/logout?client_id=...&returnTo=...` endpoint instead of straight to
  `/ui/login` - not implemented here, since it changes existing, working logout behavior.
