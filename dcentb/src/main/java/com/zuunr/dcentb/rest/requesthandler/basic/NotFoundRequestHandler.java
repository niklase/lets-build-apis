package com.zuunr.dcentb.rest.requesthandler.basic;

import com.zuunr.dcentb.rest.Request;
import com.zuunr.dcentb.rest.Response;
import com.zuunr.dcentb.rest.controller.RequestHandler;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonValue;
import com.zuunr.json.schema.JsonSchema;

public class NotFoundRequestHandler implements RequestHandler {
    @Override
    public Response process(Request request) {
        // No per-operation config is wired into this framework-level handler, so there's no
        // route-specific schema to validate against - the real "uri" the request named is
        // deliberately failed instead.
        JsonSchema schema = ApiErrorResponses.constFail(JsonArray.EMPTY, "uri", JsonValue.NULL, "No resource found at this path.");
        return new Response(ApiErrorResponses.respond(404, request.asJsonObject().jsonValue(), schema));
    }
};
