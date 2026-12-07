package com.zuunr.dcentb.rest.util;

import com.zuunr.json.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Covers CollectionNameProvider.getCollectionName - used at request time by
 * PreOperationAccessController/DecoratorResolver/ItemDecoratorProcessor/FormAccessController to
 * resolve a path back to its logical collection, including the synthetic CRUD form paths
 * (html-ui-rendering-design.md's full-CRUD-HTML-UI extension, section 10).
 */
class CollectionNameProviderTest {

    @Test
    @DisplayName("a plain collection path resolves to itself")
    void plainCollectionPath() {
        assertEquals("todos", CollectionNameProvider.getCollectionName(path("/todos")));
    }

    @Test
    @DisplayName("an item path strips the trailing \"{id}\"")
    void itemPathStripsId() {
        assertEquals("todos", CollectionNameProvider.getCollectionName(path("/todos/{id}")));
    }

    @Test
    @DisplayName("a \"getCollection\" path strips that suffix")
    void getCollectionPathStripsSuffix() {
        assertEquals("todos", CollectionNameProvider.getCollectionName(path("/todos/getCollection")));
    }

    @Test
    @DisplayName("the synthetic \".../new\" form path strips that suffix")
    void newFormPathStripsSuffix() {
        assertEquals("todos", CollectionNameProvider.getCollectionName(path("/todos/new")));
    }

    @Test
    @DisplayName("the synthetic \".../{id}/edit\" form path strips both \"/edit\" and \"{id}\"")
    void editFormPathStripsBothSuffixes() {
        assertEquals("todos", CollectionNameProvider.getCollectionName(path("/todos/{id}/edit")));
    }

    private static JsonObject path(String path) {
        return JsonObject.EMPTY.put("path", path);
    }
}
