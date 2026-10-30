package com.zuunr.dcentb.rest.processor.apimodel;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers CollectionItemsDecoratorProcessor's reuse of a collection's existing
 * "ItemDecorator" (same class and resolution convention as ItemDecoratorProcessor) to
 * decorate every item in a GET-collection response.
 */
class CollectionItemsDecoratorProcessorTest {

    private static final String BASE_PACKAGE = "com.zuunr.dcentb.itemdecoratortest";

    private static JsonValue configFor(String path, String basePackage) {
        JsonObject config = JsonObject.EMPTY.put("path", path);
        if (basePackage != null) {
            config = config.put("x-dcentb", JsonObject.EMPTY.put("decoratorBasePackage", basePackage));
        }
        return config.jsonValue();
    }

    private static JsonObject requestContextWithPersistedCollectionItems(JsonValue... items) {
        return JsonObject.EMPTY.put("persistedCollectionItems", JsonArray.of((Object[]) items));
    }

    @Test
    void decoratesEveryItemUsingTheCollectionsItemDecorator() {
        CollectionItemsDecoratorProcessor processor = new CollectionItemsDecoratorProcessor(configFor("/widgets", BASE_PACKAGE));

        JsonObject requestContext = requestContextWithPersistedCollectionItems(
                JsonObject.EMPTY.put("foo", "a").jsonValue(),
                JsonObject.EMPTY.put("foo", "b").jsonValue());

        JsonObject result = processor.process(requestContext);

        JsonArray items = result.get("decoratedItems").getJsonArray();
        assertEquals(2, items.size());
        assertTrue(items.get(0).get("decorated").getBoolean());
        assertEquals("a", items.get(0).get("foo").getString());
        assertTrue(items.get(1).get("decorated").getBoolean());
        assertEquals("b", items.get(1).get("foo").getString());

        assertFalse(result.containsKey("itemState"));
        assertFalse(result.containsKey("currentState"));
        assertFalse(result.containsKey("newState"));
    }

    @Test
    void noOpWhenBasePackageNotConfigured() {
        CollectionItemsDecoratorProcessor processor = new CollectionItemsDecoratorProcessor(configFor("/widgets", null));

        JsonObject requestContext = requestContextWithPersistedCollectionItems(JsonObject.EMPTY.put("foo", "a").jsonValue());

        assertEquals(requestContext.put("decoratedItems", JsonArray.of(JsonObject.EMPTY.put("foo", "a"))), processor.process(requestContext));
    }

    @Test
    void noOpWhenNoMatchingClassExistsForCollection() {
        CollectionItemsDecoratorProcessor processor = new CollectionItemsDecoratorProcessor(configFor("/students", BASE_PACKAGE));

        JsonObject requestContext = requestContextWithPersistedCollectionItems(JsonObject.EMPTY.put("foo", "a").jsonValue());

        assertEquals(requestContext.put("decoratedItems", JsonArray.of(JsonObject.EMPTY.put("foo", "a"))), processor.process(requestContext));
    }
}
