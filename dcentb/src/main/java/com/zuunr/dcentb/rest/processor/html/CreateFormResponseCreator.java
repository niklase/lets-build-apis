package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;

/**
 * The last processor for "GET .../new": there's no current item to read (unlike
 * {@code EditFormRequestHandler}), so this just produces an empty, successful body for
 * {@code HtmlViewModelBuilder}'s "x-dcentb-form" branch to build a blank form from - see the
 * full-CRUD-HTML-UI design, section 3.
 * <p>
 * Sets UNRESTRICTED_ACCESS for the same reason {@code CollectionsIndexBuilder} does: this
 * body isn't a per-collection API resource with a field-level response schema for
 * ResponseAccessController to filter against - it's a framework page.
 */
public class CreateFormResponseCreator extends Processor {

    public CreateFormResponseCreator(JsonValue config) {
        super(config);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {
        if (requestContext.get(RESPONSE) != null) {
            return requestContext;
        }
        return requestContext
                .put(UNRESTRICTED_ACCESS, true)
                .put(RESPONSE, JsonObject.EMPTY.put("status", 200).put("body", JsonObject.EMPTY));
    }
}
