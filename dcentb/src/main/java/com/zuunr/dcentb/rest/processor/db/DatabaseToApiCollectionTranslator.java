package com.zuunr.dcentb.rest.processor.db;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonArrayBuilder;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

public class DatabaseToApiCollectionTranslator extends Processor {

    public DatabaseToApiCollectionTranslator(JsonValue config) {
        super(config);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject mongoResult = requestContext.get("dbResult", JsonObject.EMPTY).getJsonObject();

        JsonArrayBuilder itemsBuilder = JsonArray.EMPTY.builder();
        for (JsonValue item : mongoResult.get("cursor").get("firstBatch").getJsonArray()) {
            itemsBuilder.add(DatabaseToApiItemTranslator.getRestItem(item.getJsonObject()));
        }
        return requestContext
                .put("response", JsonObject.EMPTY
                        .put("status", 200)
                        .put("body", JsonObject.EMPTY
                                .put("items", itemsBuilder.build())));
    }
}