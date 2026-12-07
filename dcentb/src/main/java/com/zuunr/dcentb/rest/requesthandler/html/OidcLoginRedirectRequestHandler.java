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
