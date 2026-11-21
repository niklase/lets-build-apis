package com.zuunr.dcentb.rest.processor.db;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

public class DatabaseCommandResponseVerifier extends Processor {

    public DatabaseCommandResponseVerifier(JsonValue config) {
        super(config);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject mongoCommand = requestContext.get("dbCommand", JsonValue.NULL).getJsonObject();
        if (mongoCommand != null) {
            JsonObject mongoResult = requestContext.get("dbResult", JsonValue.NULL).getJsonObject();
            if (!mongoResult.get("ok").getInteger().equals(1)) {
                return requestContext.put("response", JsonObject.EMPTY.put("status", 500));
            } else {
                JsonArray writeErrors = mongoResult.get("writeErrors", JsonValue.NULL).getJsonArray();
                if (writeErrors != null && !writeErrors.isEmpty()) {
                    int code = writeErrors.get(0).get("code").getInteger();
                    if (code == 11000) {
                        return requestContext.put("response", conflictResponse("The request conflicts with the current state of the resource."));
                    }
                    return requestContext.put("response", JsonObject.EMPTY.put("status", 500));
                }
                // A delete command matching zero documents (DatabaseCUDItemCommandCreator's
                // "_id AND meta.etag" precondition) means the item was modified or deleted by
                // someone else after this request read it as currentState - an optimistic-
                // concurrency conflict, not a no-op. CurrentStateFromDatabaseApplier already
                // returned 404 earlier in this same request if the item never existed at all,
                // so by the time we're here "matched nothing" can only mean "matched nothing
                // anymore" - 409, the same status a stale-etag PATCH gets from the writeErrors
                // branch above.
                JsonObject deleteCommand = mongoCommand.get("delete", JsonValue.NULL).getJsonObject();
                if (deleteCommand != null) {
                    Integer deletedCount = mongoResult.get("n", JsonValue.NULL).getInteger();
                    if (deletedCount != null && deletedCount == 0) {
                        return requestContext.put("response", conflictResponse("The resource was modified or removed by another request before this one completed."));
                    }
                }
            }
        }

        return requestContext;
    }

    // No real request field is at fault for a backend conflict (it's a concurrent write
    // outcome, not something the client's request itself got wrong), so this is a deliberate,
    // synthetic violation rather than a validation of a real field. "backend", never "database"
    // or "Mongo" - the client-facing API has no concept of what storage backs it.
    private static JsonObject conflictResponse(String description) {
        JsonValue instance = JsonObject.EMPTY.put("conflict", true).jsonValue();
        return ApiErrorResponses.respond(409, instance, ApiErrorResponses.constFail(JsonArray.EMPTY, "conflict", JsonValue.FALSE, description));
    }
}
