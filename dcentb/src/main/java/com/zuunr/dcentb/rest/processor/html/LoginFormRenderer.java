package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.FreemarkerRenderer;
import com.zuunr.dcentb.rest.html.NextParam;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * "GET /ui/login" - unauthenticated by construction (no AuthenticationProcessor in this
 * handler's chain at all). See html-ui-rendering-design.md section 8.
 * <p>
 * Renders templates/html-ui/login.ftlh directly - the one hand-written, non-schema-driven
 * page in the whole HTML UI, same as "/swagger"'s page is hand-written outside the generic
 * x-ui machinery entirely. There is no JSON resource behind a login form, so
 * HtmlViewModelBuilder plays no part here.
 */
public class LoginFormRenderer extends Processor {

    private final JsonArray oidcBrowserLoginSchemes;
    private FreemarkerRenderer renderer;

    public LoginFormRenderer(JsonValue config) {
        super(config);
        this.oidcBrowserLoginSchemes = config.getJsonObject().get(JsonArray.of(X_DCENTB, "oidc", "browserLoginSchemes"), JsonArray.EMPTY).getJsonArray();
    }

    /** Test-only seam: skips the Spring-context lookup renderer() would otherwise do on first use. */
    LoginFormRenderer(JsonValue config, FreemarkerRenderer renderer) {
        this(config);
        this.renderer = renderer;
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        String next = NextParam.fromUri(request.get("uri", JsonValue.NULL).getString());
        String safeNext = NextParam.isSafeRedirectTarget(next) ? next : "/ui";

        String html = renderer().render("login.ftlh", JsonObject.EMPTY
                .put("next", safeNext)
                .put("oidcBrowserLoginSchemes", oidcBrowserLoginSchemes.jsonValue()));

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
