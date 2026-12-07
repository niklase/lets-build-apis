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
