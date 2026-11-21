package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.schema.JsonSchema;

public class UserInfoProvider extends Processor {

    private JsonObject config;

    private static JsonObject users = JsonObject.EMPTY
            .put("user1234", JsonObject.EMPTY
                    .put("userPermissions", JsonArray.of("ADMIN")) // Should be determined via user role
            );

    public UserInfoProvider(JsonValue config){
        super(config);
        this.config = config.getJsonObject();
    }

    @Override
    public JsonObject process(JsonObject requestContext) {

        JsonObject authenticatedUser = requestContext.get("authenticatedUser", JsonObject.EMPTY).getJsonObject();
        JsonValue userId = requestContext.get("authenticatedUser", JsonObject.EMPTY).get("userId");
        if (userId == null) {
            JsonSchema schema = ApiErrorResponses.requiredField(JsonArray.of("authenticatedUser"), "userId", "Missing authenticated user id");
            return requestContext.put(RESPONSE, ApiErrorResponses.respond(401, requestContext.jsonValue(), schema));
        }

        JsonObject userInfo = config.get("x-dcentb", JsonObject.EMPTY).get("users", JsonObject.EMPTY).get(userId.getString(), JsonObject.EMPTY).getJsonObject();

        return requestContext.put("authenticatedUser", userInfo.putAll(authenticatedUser));
    }
}