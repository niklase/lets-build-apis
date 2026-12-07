package com.zuunr.dcentb.rest.util;

import com.zuunr.json.JsonObject;

public class CollectionNameProvider {

    private static final String GET_COLLECTION = "/getCollection";
    private static final String ITEM_ID = "/{id}";

    /**
     * Strips a trailing "/new"/"/edit" first - the synthetic CRUD form pages
     * ({@code RequestHandlerProvider#withCrudFormPathsAndActions}) resolve to the same
     * logical collection as the real path they're derived from, e.g. "/todos/{id}/edit" ->
     * "/todos/{id}" -> "todos" - before the existing "/getCollection"/"{id}" stripping.
     */
    public static String getCollectionName(JsonObject operation) {
        String path = operation.get("path").getString();
        String collectionName = path.substring(1);

        collectionName = collectionName.replaceFirst("/(new|edit)$", "");
        String modified = collectionName.replaceFirst("[/]((getCollection)|([{][^}]+[}]))$", "");

        return modified;
    }



}
