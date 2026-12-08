package com.zuunr.demo.students.collections.students;

import com.zuunr.dcentb.rest.Response;
import com.zuunr.dcentb.rest.controller.SystemApiClient;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.spring.DcentbApplicationContextHolder;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Demo-only illustration of the ItemDecorator convention: computes "attendanceStatus"
 * from "attendancePercent" on whichever state it's handed via "itemState". Picked up
 * automatically by CurrentStateItemDecorator/NewStateItemDecorator because
 * students-demo.openapi.json sets x-dcentb.decoratorBasePackage=com.zuunr.demo.students and this
 * class sits at &lt;that package&gt;.collections.students.ItemDecorator.
 *
 * Also embeds "teacher" - the full teachers/{id} item referenced by this student's
 * "teacherId" - so the students stateTransitionSchema can require newState.teacher.status
 * to enforce, declaratively, that the referenced teacher genuinely exists before a student
 * write is accepted (rather than as a database foreign-key constraint).
 *
 * The teacher lookup goes through the REST API (SystemApiClient), as SUPERUSER - never
 * MongoJsonDB directly. See dcentb's docs/no-direct-db-access-from-app-code.md for why that's
 * a hard rule, not a style preference, for any ItemDecorator/CollectionDecorator/TaskProcessor.
 *
 * SystemApiClient is resolved lazily, inside process() - not in the constructor. This class is,
 * unlike a TaskProcessor, resolved reflectively per operation (ItemDecoratorProcessor.
 * resolveDelegate) while RequestHandlerProvider is still being constructed; SystemApiClient is a
 * Spring bean that depends (via Controller) on that same RequestHandlerProvider, so resolving it
 * eagerly in this class's constructor would be a circular dependency in a real Spring-booted app,
 * not just a test-harness problem. By the time process() actually runs (an in-flight request),
 * the whole app has finished starting, so the lookup is safe. See SystemApiClient's own Javadoc -
 * this mirrors the exact pattern it documents for reflectively-constructed TaskProcessors.
 */
public class ItemDecorator extends Processor {

    private static final Logger LOG = LoggerFactory.getLogger(ItemDecorator.class);

    public ItemDecorator(JsonValue config) {
        super(config);
    }

    @Override
    public JsonObject process(JsonObject requestContext) {

        JsonObject itemState = requestContext.get("itemState", JsonValue.NULL).getJsonObject();

        JsonValue attendancePercent = itemState.get("attendancePercent");
        if (attendancePercent != null && attendancePercent.isJsonNumber()) {
            String attendanceStatus = attendancePercent.getInteger() < 60 ? "AT_RISK" : "OK";
            itemState = itemState.put("attendanceStatus", attendanceStatus);
        }

        JsonValue email = itemState.get("email");
        if (email != null) {
            itemState = itemState.put("email", email.getString().toLowerCase());
        }

        JsonValue teacherId = itemState.get("teacherId");
        if (teacherId != null && teacherId.isString()) {
            JsonObject teacher = findTeacher(teacherId.getString());
            if (teacher != null) {
                itemState = itemState.put("teacher", teacher.jsonValue());
            } else {
                itemState = itemState.remove("teacher");
            }
        }

        return requestContext.put("itemState", itemState);
    }

    private JsonObject findTeacher(String teacherId) {
        SystemApiClient systemApiClient = DcentbApplicationContextHolder.get().getBean(SystemApiClient.class);
        Response<?> response = systemApiClient.call("GET", "/teachers/" + teacherId, null);

        if (response.getStatus() == 404) {
            return null;
        }
        if (response.getStatus() != 200) {
            LOG.warn("[students.ItemDecorator] GET /teachers/{} returned {} while embedding teacher - leaving it unset", teacherId, response.getStatus());
            return null;
        }
        return response.getBody().getJsonObject();
    }
}
