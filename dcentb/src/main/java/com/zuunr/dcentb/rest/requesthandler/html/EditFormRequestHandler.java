package com.zuunr.dcentb.rest.requesthandler.html;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.*;
import com.zuunr.dcentb.rest.processor.accesscontrol.AuthenticationProcessor;
import com.zuunr.dcentb.rest.processor.accesscontrol.CurrentStateAccessController;
import com.zuunr.dcentb.rest.processor.accesscontrol.RequestAccessController;
import com.zuunr.dcentb.rest.processor.accesscontrol.UserInfoProvider;
import com.zuunr.dcentb.rest.processor.apimodel.CurrentStateItemDecorator;
import com.zuunr.dcentb.rest.processor.db.DatabaseCommandReadCreator;
import com.zuunr.dcentb.rest.processor.db.DatabaseCommandResponseVerifier;
import com.zuunr.dcentb.rest.processor.db.DatabaseCommandRunner;
import com.zuunr.dcentb.rest.processor.html.FormAccessController;
import com.zuunr.json.JsonValue;

/**
 * "GET &lt;collection&gt;/{id}/edit" - a pre-filled edit form. Reuses exactly the same Mongo-read
 * pipeline {@code ReadItemRequestHandler} does (this is why {@code RequestHandlerProvider}
 * synthesizes this path *before* {@code EffectiveOpenApiDoc} runs - see
 * {@code withCrudFormPathsAndActions}'s javadoc - so "x-dcentb.mongodb.collection" is baked
 * onto it exactly like any real operation's). The only addition is
 * {@link FormAccessController}, gating the coarse write-permission check a plain read
 * wouldn't otherwise apply - inserted right after authentication, before anything else runs.
 * See the full-CRUD-HTML-UI design, section 3.
 */
public class EditFormRequestHandler extends RequestHandlerBase {

    private final Processor[] processors;

    public EditFormRequestHandler(JsonValue config) {
        super(config);

        processors = new Processor[]{
                config.as(AuthenticationProcessor.class),
                config.as(FormAccessController.class),
                config.as(OASRequestDeserializer.class),
                config.as(UserInfoProvider.class),
                config.as(RequestAccessController.class),
                config.as(DatabaseCommandReadCreator.class),
                config.as(DatabaseCommandRunner.class),
                config.as(DatabaseCommandResponseVerifier.class),
                config.as(CurrentStateFromDatabaseApplier.class),
                config.as(CurrentStateItemDecorator.class),
                config.as(CurrentStateAccessController.class),
                config.as(CurrentStateResponseCreator.class),
        };
    }

    @Override
    public Processor[] getProcessors() {
        return processors;
    }
}
