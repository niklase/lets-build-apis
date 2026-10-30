package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.ContentNegotiation;
import com.zuunr.dcentb.rest.html.FreemarkerRenderer;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * The "last processor" (html-ui-rendering-design.md section 1): invoked generically, for
 * every request handler, right after ResponseAccessController - see RequestHandlerBase. A
 * no-op unless the request negotiated for HTML (ContentNegotiation.wantsHtml); JSON API
 * behavior is completely unchanged otherwise.
 * <p>
 * A 401 becomes a redirect to the login page instead of a rendered page (section 8); an
 * existing redirect (3xx) is passed through untouched. Everything else is handed to
 * HtmlViewModelBuilder, which does all the actual work of turning "config" (this operation's
 * own config, the same JsonValue every Processor already receives) merged with the live
 * requestContext into a small, FreeMarker-ready model - this class only decides *whether* to
 * render and *which* template to render it with.
 */
public class HtmlRenderingProcessor extends Processor {

    private final JsonObject config;
    private FreemarkerRenderer renderer; // lazy unless injected - see the package-private constructor

    public HtmlRenderingProcessor(JsonValue config) {
        super(config);
        this.config = config.getJsonObject();
    }

    /** Test-only seam: skips the Spring-context lookup renderer() would otherwise do on first use. */
    HtmlRenderingProcessor(JsonValue config, FreemarkerRenderer renderer) {
        this(config);
        this.renderer = renderer;
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        JsonObject requestHeaders = request.get("headers", JsonObject.EMPTY).getJsonObject();

        if (requestContext.get(HTML_ALREADY_RENDERED, JsonValue.FALSE).getBoolean()) {
            return requestContext;
        }
        if (!ContentNegotiation.wantsHtml(requestHeaders)) {
            return requestContext;
        }

        JsonObject response = requestContext.get(RESPONSE, JsonObject.EMPTY).getJsonObject();
        int status = response.get("status").getInteger();

        if (status == 401) {
            return requestContext.put(RESPONSE, redirectToLogin(request));
        }
        if (status >= 300 && status < 400) {
            return requestContext; // an existing redirect (e.g. from login) is complete already - never rewritten
        }

        JsonObject rawModel = config.putAll(requestContext);
        JsonObject viewModel = HtmlViewModelBuilder.build(rawModel);
        String body = renderer().render(templateFor(viewModel), viewModel);

        JsonObject htmlResponse = JsonObject.EMPTY
                .put("status", status)
                .put("headers", JsonObject.EMPTY.put("content-type", JsonArray.of("text/html; charset=utf-8")))
                .put("body", body);
        return requestContext.put(RESPONSE, htmlResponse);
    }

    private static String templateFor(JsonObject viewModel) {
        return viewModel.get("viewType").getString() + ".ftlh";
    }

    private FreemarkerRenderer renderer() {
        if (renderer == null) {
            renderer = FreemarkerRenderer.fromApplicationContext();
        }
        return renderer;
    }

    private JsonObject redirectToLogin(JsonObject request) {
        String originalUri = request.get("uri", JsonValue.NULL).getString();
        String next = originalUri == null ? "" : URLEncoder.encode(originalUri, StandardCharsets.UTF_8);
        return JsonObject.EMPTY
                .put("status", 303)
                .put("headers", JsonObject.EMPTY.put("location", JsonArray.of("/ui/login?next=" + next)));
    }
}
