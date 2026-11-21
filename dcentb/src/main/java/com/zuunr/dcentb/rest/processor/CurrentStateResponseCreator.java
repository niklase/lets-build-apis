package com.zuunr.dcentb.rest.processor;

import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonObjectBuilder;
import com.zuunr.json.JsonValue;

/**
 * itemId and newState will be set on requestContext
 */

public class CurrentStateResponseCreator extends Processor {

    public CurrentStateResponseCreator(JsonValue config) {
        super(config);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {


        JsonValue currentState = requestContext.get("currentState");

        if (currentState == null || currentState.isNull()) {
            // "currentState" must be explicitly present-and-null in the validated instance -
            // a "type" check never fires against a property that's simply absent.
            JsonValue instance = requestContext.put("currentState", JsonValue.NULL).jsonValue();
            return requestContext.put("response", ApiErrorResponses.respond(404, instance,
                    ApiErrorResponses.typeFail(JsonArray.EMPTY, "currentState", "object", "Resource not found")));
        }

        JsonObjectBuilder responseBuilder = JsonObject.EMPTY.builder();
        responseBuilder.put("body", currentState);
        responseBuilder.put("status", 200);

        return requestContext.put("response", responseBuilder.build());
    }
}
