package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.mongodb.MongoJsonDB;

/**
 * Provisions the collection JwtAuthenticator's userProvisioning lookup reads from (default
 * "oidc-users" - see dcentb/docs/oidc-providers-tutorial.md) from the OpenAPI document's
 * "x-dcentb.oidcUserGeneration" array - lets an admin grant an OIDC-authenticated identity its
 * permissions declaratively, the same way ApiKeyProvisioner provisions api-keys from
 * "apiKeyGeneration". Unlike an api-key, "id" isn't a secret dcentb generates - it's the
 * admin-known identity value (an email address for one scheme, an "oid" for another - whatever
 * claim that scheme's "userProvisioning.claim" names) that the authenticated token's claim gets
 * looked up by - so entries are upserted by that value (idempotent, and pick up edits on every
 * restart) instead of a freshly minted credential. One shared collection serves every
 * configured scheme: which claim is looked up is a property of the scheme doing the lookup
 * (JwtAuthenticator), not of this collection.
 */
public class OidcUserProvisioner {

    public static final String DEFAULT_COLLECTION = "oidc-users";

    public void provision(JsonObject openApiDocument) {
        JsonValue entriesValue = openApiDocument.get(JsonArray.of("x-dcentb", "oidcUserGeneration"));
        if (entriesValue == null) {
            return;
        }
        JsonArray entries = entriesValue.getJsonArray();
        if (entries == null || entries.isEmpty()) {
            return;
        }

        JsonObject xDcentb = openApiDocument.get("x-dcentb", JsonObject.EMPTY).getJsonObject();
        JsonObject mongoConfig = xDcentb.get("mongodb", JsonObject.EMPTY).getJsonObject();
        MongoJsonDB mongoJsonDB = mongoConfig.as(MongoJsonDB.class);
        String collection = xDcentb.get("oidc", JsonObject.EMPTY).get("userCollection", DEFAULT_COLLECTION).getString();

        for (int i = 0; i < entries.size(); i++) {
            provisionEntry(entries.get(i).getJsonObject(), mongoJsonDB, collection);
        }
    }

    private void provisionEntry(JsonObject entry, MongoJsonDB mongoJsonDB, String collection) {
        String id = entry.get("id").getString();

        JsonObject query = JsonObject.EMPTY.put("_id", JsonArray.of(JsonObject.EMPTY.put("$eq", id)));
        JsonObject update = JsonObject.EMPTY.put("$set", entry);
        JsonObject command = JsonObject.EMPTY.put("findAndModify", JsonObject.EMPTY
                .put("collection", collection)
                .put("query", query)
                .put("update", update)
                .put("upsert", true));

        mongoJsonDB.runCommand(command);
        System.out.println("[dcentb] oidc user provisioned  id=" + id
                + "  permissions=" + entry.get("permissions", JsonArray.EMPTY));
    }
}
