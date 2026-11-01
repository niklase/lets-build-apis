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
