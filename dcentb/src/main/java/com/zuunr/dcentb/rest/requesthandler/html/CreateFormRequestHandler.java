package com.zuunr.dcentb.rest.requesthandler.html;

import com.zuunr.dcentb.rest.controller.RequestHandlerBase;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.accesscontrol.AuthenticationProcessor;
import com.zuunr.dcentb.rest.processor.html.CreateFormResponseCreator;
import com.zuunr.dcentb.rest.processor.html.FormAccessController;
import com.zuunr.json.JsonValue;

/** "GET &lt;collection&gt;/new" - an empty create form. See the full-CRUD-HTML-UI design, section 3. */
public class CreateFormRequestHandler extends RequestHandlerBase {

    private final Processor[] processors;

    public CreateFormRequestHandler(JsonValue config) {
        super(config);
        processors = new Processor[]{
                config.as(AuthenticationProcessor.class),
                config.as(FormAccessController.class),
                config.as(CreateFormResponseCreator.class)
        };
    }

    @Override
    public Processor[] getProcessors() {
        return processors;
    }
}
