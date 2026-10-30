package com.zuunr.dcentb.rest.processor.apimodel;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonArrayBuilder;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * Runs each item of a GET-collection response through the same per-collection
 * "ItemDecorator" convention ItemDecoratorProcessor resolves for single-item GET/PUT -
 * see ItemDecoratorProcessor for the resolution rules and the "itemState" neutral-key
 * contract a decorator relies on. An app's ItemDecorator therefore needs no changes to
 * work for both a single item and every item in a collection.
 * <p>
 * No-op (returns requestContext unchanged) when the collection has no matching
 * ItemDecorator - same optionality as ItemDecoratorProcessor.
 */
public class CollectionItemsDecoratorProcessor extends Processor {

    private final Processor delegate;

    public CollectionItemsDecoratorProcessor(JsonValue config) {
        super(config);
        this.delegate = DecoratorResolver.resolve(config, "ItemDecorator");
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonArray decoratedItems;
        if (delegate == null) {
            decoratedItems = requestContext.get("persistedCollectionItems", JsonArray.EMPTY).getJsonArray();
        } else {

            JsonArray items = requestContext.get("persistedCollectionItems", JsonArray.EMPTY).getJsonArray();

            JsonArrayBuilder decoratedItemsBuilder = JsonArray.EMPTY.builder();
            for (JsonValue item : items) {
                JsonObject decorated = delegate.process(requestContext.put("itemState", item)
                        .remove("currentState").remove("newState"));
                decoratedItemsBuilder.add(decorated.get("itemState"));
            }

            decoratedItems = decoratedItemsBuilder.build();
        }
        return requestContext.put("decoratedItems", decoratedItems);
    }
}
