package com.zuunr.dcentb.itemdecoratortest.collections.widgets;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

public class CollectionDecorator extends Processor {

    public CollectionDecorator(JsonValue config) {
        super(config);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonObject collectionState = requestContext.get("collection", JsonObject.EMPTY).getJsonObject();
        JsonObject meta = collectionState.get("meta", JsonObject.EMPTY).getJsonObject();
        return requestContext.put("decoratedCollection", collectionState.put("meta", meta.put("decorated", true)));
    }
}
