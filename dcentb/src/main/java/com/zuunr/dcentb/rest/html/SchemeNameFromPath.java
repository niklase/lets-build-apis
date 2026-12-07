package com.zuunr.dcentb.rest.html;

import com.zuunr.json.JsonValue;

/**
 * Both "/ui/login/{scheme}" and "/ui/callback/{scheme}" are registered one-per-browser-login
 * OIDC security scheme (see RequestHandlerProvider.applyExternalOidcSchemes) rather than as a
 * declared "{scheme}" path parameter, so OidcLoginRedirectProcessor/OidcCallbackProcessor pull
 * the scheme name straight off their own operation's "path" - the last path segment - instead
 * of needing a dedicated path-parameter mechanism for what is otherwise a fixed, synthetic path.
 */
public final class SchemeNameFromPath {

    private SchemeNameFromPath() {
    }

    public static String extract(JsonValue operationConfig) {
        String path = operationConfig.getJsonObject().get("path").getString();
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
