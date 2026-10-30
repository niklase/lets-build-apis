package com.zuunr.dcentb.rest.processor.apimodel;

import com.zuunr.dcentb.rest.html.QueryString;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.util.QueryStringBuilder;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * Always adds pagination metadata to a GET-collection response - meta.href plus
 * top-level prev/next (each {"href": ...}, siblings of "items" and "meta" in
 * response.body) - computed from the request's own query (offset/limit/orderBy and any
 * other params, carried through unchanged except for the shifted offset). "prev" is
 * omitted when offset is already 0; "next" is omitted when fewer items than the
 * effective limit were returned.
 *
 * Also resolves, once per operation, an optional app-provided "CollectionDecorator"
 * Processor for the operation's collection - same convention as ItemDecoratorProcessor,
 * see DecoratorResolver - and delegates to it, translating items/meta/prev/next in and
 * out of a neutral "collectionState" property so the custom decorator never touches
 * "response" directly. Writing a CollectionDecorator is entirely optional: this
 * processor's default pagination behavior applies regardless of whether one exists.
 */
public class CollectionDecoratorProcessor extends Processor {

    private final Processor delegate;

    public CollectionDecoratorProcessor(JsonValue config) {
        super(config);
        this.delegate = DecoratorResolver.resolve(config, "CollectionDecorator");
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        JsonArray items = requestContext.get("decoratedItems", JsonArray.EMPTY).getJsonArray();

        JsonObject body = buildPagination(requestContext, items.size());

        JsonObject decoratedCollection = body.put("items", items);
        if (delegate != null) {
            decoratedCollection = delegate
                    .process(requestContext
                            .put("collection", decoratedCollection))
                    .get("decoratedCollection")
                    .getJsonObject();
        }

        return requestContext.put(RESPONSE, JsonObject.EMPTY.put("status", 200).put("body", decoratedCollection));
    }

    private static JsonObject buildPagination(JsonObject requestContext, int itemCount) {
        JsonObject request = requestContext.get(REQUEST, JsonObject.EMPTY).getJsonObject();
        String path = QueryString.pathOf(request.get("uri", JsonValue.NULL).getString());
        JsonObject query = request.get("query", JsonObject.EMPTY).getJsonObject();

        int limit = readIntParam(query, "limit", 100);
        int offset = readIntParam(query, "offset", 0);
        JsonObject linkQuery = query.put("limit", JsonArray.of(String.valueOf(limit)));

        JsonObject pagination = JsonObject.EMPTY.put("meta", JsonObject.EMPTY.put("href", hrefAt(path, linkQuery, offset)));

        if (offset > 0) {
            pagination = pagination.put("prev", JsonObject.EMPTY.put("href",
                    hrefAt(path, linkQuery, Math.max(0, offset - limit))));
        }
        if (itemCount == limit) {
            pagination = pagination.put("next", JsonObject.EMPTY.put("href",
                    hrefAt(path, linkQuery, offset + limit)));
        }
        return pagination;
    }

    private static String hrefAt(String path, JsonObject linkQuery, int offset) {
        JsonObject query = linkQuery.put("offset", JsonArray.of(String.valueOf(offset)));
        return path + "?" + QueryStringBuilder.build(query);
    }

    private static int readIntParam(JsonObject query, String name, int defaultValue) {
        JsonValue values = query.get(name);
        if (values != null && values.getJsonArray().size() == 1) {
            JsonValue value = values.getJsonArray().get(0);
            return value.isString() ? Integer.parseInt(value.getString()) : value.getLong().intValue();
        }
        return defaultValue;
    }
}
