package com.zuunr.dcentb.rest.processor.accesscontrol;

import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.mongodb.MongoJsonDB;

/**
 * Provisions the collection JwtAuthenticator's userProvisioning lookup reads from (default
 * "auth0-users" - see dcentb/docs/auth0-browser-login-tutorial.md) from the OpenAPI document's
 * "x-dcentb.auth0UserGeneration" array - lets an admin grant a Google/Auth0 login's permissions
 * declaratively, the same way ApiKeyProvisioner provisions api-keys from "apiKeyGeneration".
 * Unlike an api-key, "email" isn't a secret dcentb generates - it's the admin-known identity the
 * authenticated ID token's "email" claim gets looked up by - so entries are upserted by that
 * value (idempotent, and pick up edits on every restart) instead of a freshly minted credential.
 */
public class Auth0UserProvisioner {

    public static final String DEFAULT_COLLECTION = "auth0-users";

    public void provision(JsonObject openApiDocument) {
        JsonValue entriesValue = openApiDocument.get(JsonArray.of("x-dcentb", "auth0UserGeneration"));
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
        String collection = xDcentb.get("auth0", JsonObject.EMPTY).get("userCollection", DEFAULT_COLLECTION).getString();

        for (int i = 0; i < entries.size(); i++) {
            provisionEntry(entries.get(i).getJsonObject(), mongoJsonDB, collection);
        }
    }

    private void provisionEntry(JsonObject entry, MongoJsonDB mongoJsonDB, String collection) {
        String email = entry.get("email").getString();

        JsonObject query = JsonObject.EMPTY.put("_id", JsonArray.of(JsonObject.EMPTY.put("$eq", email)));
        JsonObject update = JsonObject.EMPTY.put("$set", entry);
        JsonObject command = JsonObject.EMPTY.put("findAndModify", JsonObject.EMPTY
                .put("collection", collection)
                .put("query", query)
                .put("update", update)
                .put("upsert", true));

        mongoJsonDB.runCommand(command);
        System.out.println("[dcentb] auth0 user provisioned  email=" + email
                + "  permissions=" + entry.get("permissions", JsonArray.EMPTY));
    }
}
