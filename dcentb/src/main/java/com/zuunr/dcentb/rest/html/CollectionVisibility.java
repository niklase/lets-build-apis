package com.zuunr.dcentb.rest.html;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * The one coarse, best-effort "can this caller even attempt something on this collection"
 * check, shared by every place the HTML UI decides whether to show a link/button/page at
 * all: the "/ui" dashboard (which collections to list), the collection/item views' Add/Edit/
 * Delete affordances, and the create/edit form handlers' own gate. Originally lived only in
 * {@code CollectionsIndexBuilder}; factored out once more call sites needed the identical
 * check - see html-ui-rendering-design.md's full-CRUD-HTML-UI extension.
 * <p>
 * Deliberately not the precise, field-level check {@code PreOperationAccessController}/
 * {@code ResponseAccessController} do on the real request: "does any of the caller's
 * permissions have an entry under this collection's own permissions block" - a caller
 * slipping through here that the real operation would then 403 on is a cosmetic UI
 * inaccuracy (a visible link/button that 403s if clicked), not a security hole, since actual
 * enforcement happens unchanged, independently of this check.
 */
public final class CollectionVisibility {

    private CollectionVisibility() {
    }

    public static boolean isVisibleTo(JsonArray callerPermissions, JsonObject collectionConfig) {
        if (callerPermissions == null) {
            return true; // no security scheme configured at all - the rest of the API is equally open
        }
        JsonObject permissions = collectionConfig.get("permissions", JsonObject.EMPTY).getJsonObject();
        for (JsonValue permission : callerPermissions) {
            String permissionName = permission.getString();
            if (Processor.SUPERUSER_PERMISSION.equals(permissionName) || permissions.containsKey(permissionName)) {
                return true;
            }
        }
        return false;
    }
}
