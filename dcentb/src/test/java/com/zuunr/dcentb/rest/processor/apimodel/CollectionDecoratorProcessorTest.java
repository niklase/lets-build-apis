package com.zuunr.dcentb.rest.processor.apimodel;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers CollectionDecoratorProcessor's default pagination metadata (meta.href plus
 * top-level prev/next, siblings of "items"/"meta" in response.body) and its optional
 * delegation to an app-provided "CollectionDecorator" via the neutral "collectionState"
 * key - same resolution convention as ItemDecoratorProcessor, see DecoratorResolver.
 */
class CollectionDecoratorProcessorTest {

    private static final String BASE_PACKAGE = "com.zuunr.dcentb.itemdecoratortest";

    private static JsonValue configFor(String path, String basePackage) {
        JsonObject config = JsonObject.EMPTY.put("path", path);
        if (basePackage != null) {
            config = config.put("x-dcentb", JsonObject.EMPTY.put("decoratorBasePackage", basePackage));
        }
        return config.jsonValue();
    }

    private static JsonObject requestContextFor(String uri, JsonObject query, int itemCount) {
        JsonArray items = JsonArray.EMPTY;
        for (int i = 0; i < itemCount; i++) {
            items = items.add(JsonObject.EMPTY.put("id", "item-" + i));
        }
        return JsonObject.EMPTY
                .put("request", JsonObject.EMPTY.put("uri", uri).put("query", query))
                .put("decoratedItems", items);
    }

    private static JsonObject queryOf(String offset, String limit, String... orderBy) {
        JsonObject query = JsonObject.EMPTY
                .put("offset", JsonArray.of(offset))
                .put("limit", JsonArray.of(limit));
        if (orderBy.length > 0) {
            query = query.put("orderBy", JsonArray.of((Object[]) orderBy));
        }
        return query;
    }

    @Test
    void addsHrefPrevAndNextMirroringTheConfirmedExample() {
        CollectionDecoratorProcessor processor = new CollectionDecoratorProcessor(configFor("/students", null));

        JsonObject query = queryOf("60", "20", "teacherId desc", "name");
        JsonObject requestContext = requestContextFor(
                "/students?offset=60&limit=20&orderBy=teacherId+desc,name", query, 20);

        JsonObject body = processor.process(requestContext).get("response").get("body").getJsonObject();

        assertEquals("/students?offset=60&limit=20&orderBy=teacherId+desc,name",
                body.get("meta").get("href").getString());
        assertEquals("/students?offset=40&limit=20&orderBy=teacherId+desc,name",
                body.get("prev").get("href").getString());
        assertEquals("/students?offset=80&limit=20&orderBy=teacherId+desc,name",
                body.get("next").get("href").getString());
    }

    @Test
    void omitsPrevAtFirstPage() {
        CollectionDecoratorProcessor processor = new CollectionDecoratorProcessor(configFor("/students", null));

        JsonObject requestContext = requestContextFor("/students?offset=0&limit=20", queryOf("0", "20"), 20);

        JsonObject body = processor.process(requestContext).get("response").get("body").getJsonObject();

        assertFalse(body.containsKey("prev"));
        assertTrue(body.containsKey("next"));
    }

    @Test
    void omitsNextOnPartialLastPage() {
        CollectionDecoratorProcessor processor = new CollectionDecoratorProcessor(configFor("/students", null));

        JsonObject requestContext = requestContextFor("/students?offset=40&limit=20", queryOf("40", "20"), 5);

        JsonObject body = processor.process(requestContext).get("response").get("body").getJsonObject();

        assertTrue(body.containsKey("prev"));
        assertFalse(body.containsKey("next"));
    }

    @Test
    void delegatesToConfiguredCollectionDecoratorAndRoundTripsCollectionState() {
        CollectionDecoratorProcessor processor = new CollectionDecoratorProcessor(configFor("/widgets", BASE_PACKAGE));

        JsonObject requestContext = requestContextFor("/widgets?offset=0&limit=20", queryOf("0", "20"), 5);

        JsonObject result = processor.process(requestContext);
        JsonObject body = result.get("response").get("body").getJsonObject();

        assertTrue(body.get("meta").get("decorated").getBoolean());
        assertFalse(result.containsKey("collectionState"));
    }
}
