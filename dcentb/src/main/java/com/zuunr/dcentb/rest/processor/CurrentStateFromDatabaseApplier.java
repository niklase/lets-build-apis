package com.zuunr.dcentb.rest.processor;

import com.zuunr.dcentb.rest.processor.db.DatabaseToApiItemTranslator;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

public class CurrentStateFromDatabaseApplier extends Processor {


    private boolean _404ForCurrentStateNull;
    private DatabaseToApiItemTranslator databaseToApiItemTranslator;

    public CurrentStateFromDatabaseApplier(JsonValue config) {
        super(config);
        String method = config.get("method").getString();
        _404ForCurrentStateNull = method.equals("patch") || method.equals("delete");
    }

    @Override
    public JsonObject process(JsonObject requestContect) {
        JsonValue currentState = requestContect
                .get("dbResult", JsonObject.EMPTY)
                .get("cursor", JsonObject.EMPTY)
                .get("firstBatch", JsonArray.of(JsonValue.NULL))
                .getJsonArray()
                .get(0, JsonValue.NULL);

        if (_404ForCurrentStateNull && currentState.isNull()) {
            JsonValue instance = requestContect.put("currentState", currentState).jsonValue();
            return requestContect
                    .put("response", ApiErrorResponses.respond(404, instance,
                            ApiErrorResponses.typeFail(JsonArray.EMPTY, "currentState", "object", "Resource not found")));
        }

        return requestContect.put("currentState", currentState.isNull()
                ? currentState :
                DatabaseToApiItemTranslator.getRestItem(currentState.getJsonObject()).jsonValue());
    }
}
