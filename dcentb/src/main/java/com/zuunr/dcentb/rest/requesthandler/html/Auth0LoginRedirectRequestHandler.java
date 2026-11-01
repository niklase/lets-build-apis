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
