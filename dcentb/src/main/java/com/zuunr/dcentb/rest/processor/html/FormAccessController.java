package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.CollectionVisibility;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.util.CollectionNameProvider;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * The coarse write-permission gate for {@code CreateFormRequestHandler}/
 * {@code EditFormRequestHandler} - "does this caller have any permission at all on this
 * collection" via the shared {@link CollectionVisibility} check, run right after
 * {@code AuthenticationProcessor}. A plain "GET .../{id}/edit" read pipeline (reused from
 * {@code ReadItemRequestHandler}) would otherwise only enforce *read* access - this is what
 * stops a caller who can read an item but not write it from ever reaching the edit form.
 */
public class FormAccessController extends Processor {

    private final JsonObject collectionConfig;

    public FormAccessController(JsonValue config) {
        super(config);
        JsonObject configObject = config.getJsonObject();
        String collectionName = CollectionNameProvider.getCollectionName(configObject);
        this.collectionConfig = configObject.get(JsonArray.of(X_DCENTB, "collections", collectionName), JsonObject.EMPTY).getJsonObject();
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        if (requestContext.get(RESPONSE) != null) {
            return requestContext; // AuthenticationProcessor already produced a response (e.g. 401)
        }

        JsonValue authenticatedUser = requestContext.get("authenticatedUser");
        JsonArray callerPermissions = authenticatedUser == null ? null : authenticatedUser.get("permissions", JsonArray.EMPTY).getJsonArray();
        if (CollectionVisibility.isVisibleTo(callerPermissions, collectionConfig)) {
            return requestContext;
        }
        return requestContext.put(RESPONSE, JsonObject.EMPTY.put("status", 403).put("body", JsonObject.EMPTY));
    }
}
