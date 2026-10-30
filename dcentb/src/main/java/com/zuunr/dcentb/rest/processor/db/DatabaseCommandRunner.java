package com.zuunr.dcentb.rest.processor.db;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.mongodb.MongoJsonDB;

public class DatabaseCommandRunner extends Processor {

    private MongoJsonDB jsonDB;

    public DatabaseCommandRunner(JsonValue config) {
        super(config);
        jsonDB = config.as(MongoJsonDBHandle.class).getMongoJsonDB();
    }

    @Override
    public JsonObject process(JsonObject requestContext) {

        JsonObject mongoCommand = requestContext.get("dbCommand", JsonValue.NULL).getJsonObject();
        if (mongoCommand != null) {
            requestContext = requestContext.put("dbResult", jsonDB.runCommand(mongoCommand));
        }
        return requestContext;
    }
}
