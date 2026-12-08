package com.zuunr.dcentb.rest.requesthandler;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.*;
import com.zuunr.dcentb.rest.processor.accesscontrol.*;
import com.zuunr.dcentb.rest.processor.apimodel.CollectionDecoratorProcessor;
import com.zuunr.dcentb.rest.processor.apimodel.CollectionItemsDecoratorProcessor;
import com.zuunr.dcentb.rest.processor.db.DatabaseCommandResponseVerifier;
import com.zuunr.dcentb.rest.processor.db.DatabaseCommandRunner;
import com.zuunr.dcentb.rest.processor.db.DatabaseReadCollectionCommandCreator;
import com.zuunr.dcentb.rest.processor.db.DatabaseToApiCollectionTranslator;
import com.zuunr.json.JsonValue;

public class ReadCollectionRequestHandler extends RequestHandlerBase {

    private Processor[] processors;

    public ReadCollectionRequestHandler(JsonValue config) {
        super(config);

        processors = new Processor[] {
                config.as(AuthenticationProcessor.class),
                config.as(OASRequestDeserializer.class),
                config.as(UserInfoProvider.class),
                config.as(PostGetCollectionBodyToQueryProcessor.class),            // Runs before RequestAccessController so a POST getCollection body is remodelled into the same request.query shape a GET uses, letting both be validated by one shared permission schema
                config.as(RequestAccessController.class),
                config.as(DatabaseReadCollectionCommandCreator.class),             // This one could be part of the DatabaseCommandCreator
                config.as(DatabaseCommandRunner.class),                 // create new state (get current state)
                config.as(DatabaseCommandResponseVerifier.class),       // create new state (get current state -> item)
                config.as(DatabaseToApiCollectionTranslator.class),
                config.as(CollectionItemsDecoratorProcessor.class),
                config.as(CollectionDecoratorProcessor.class)
        };
    }

    @Override
    public Processor[] getProcessors() {
        return processors;
    }
}
