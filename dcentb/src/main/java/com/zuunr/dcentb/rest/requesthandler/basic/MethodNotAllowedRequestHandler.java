package com.zuunr.dcentb.rest.requesthandler.basic;

import com.zuunr.dcentb.rest.Request;
import com.zuunr.dcentb.rest.Response;
import com.zuunr.dcentb.rest.controller.RequestHandler;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonValue;
import com.zuunr.json.schema.JsonSchema;

public class MethodNotAllowedRequestHandler implements RequestHandler {
    @Override
    public Response process(Request request) {
        // No per-operation config is wired into this framework-level handler, so there's no
        // route-specific schema to validate against - the real "method" the request used is
        // deliberately failed instead.
        JsonSchema schema = ApiErrorResponses.constFail(JsonArray.EMPTY, "method", JsonValue.NULL, "Method not allowed for this resource.");
        return new Response(ApiErrorResponses.respond(405, request.asJsonObject().jsonValue(), schema));
    }
};
