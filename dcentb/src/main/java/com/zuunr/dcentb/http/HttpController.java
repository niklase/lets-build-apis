package com.zuunr.dcentb.http;

import com.zuunr.dcentb.rest.Request;
import com.zuunr.dcentb.rest.controller.Controller;
import com.zuunr.dcentb.rest.util.ApiErrorResponses;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.schema.JsonSchema;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

/**
 * @author Niklas Eldberger
 */

@Order(Ordered.LOWEST_PRECEDENCE)
@RestController
public class HttpController {

    private final RequestUtil requestUtil;
    private final Controller restController;

    @Autowired
    public HttpController(Controller restController) {
        this(restController, new RequestUtil());
    }

    HttpController(Controller restController, RequestUtil requestUtil) {
        this.restController = restController;
        this.requestUtil = requestUtil;
    }

    @PutMapping(value = "**")
    public ResponseEntity<String> putAny(HttpServletRequest serverHttpRequest) {
        return executeRestOperation(serverHttpRequest);
    }

    @PatchMapping(value = "**")
    public ResponseEntity<String> patchAny(HttpServletRequest serverHttpRequest) {
        return executeRestOperation(serverHttpRequest);
    }

    @PostMapping(value = "**")
    public ResponseEntity<String> postAny(HttpServletRequest serverHttpRequest) {
        return executeRestOperation(serverHttpRequest);
    }

    @GetMapping(value = "**")
    public ResponseEntity<String> getAny(HttpServletRequest serverHttpRequest) {
        return executeRestOperation(serverHttpRequest);
    }

    @DeleteMapping(value = "**")
    public ResponseEntity<String> deleteAny(HttpServletRequest serverHttpRequest) {
        return executeRestOperation(serverHttpRequest);
    }

    private ResponseEntity<String> executeRestOperation(HttpServletRequest httpRequest) {
        Request request;
        try {
            request = requestUtil.createRequest(httpRequest);
        } catch (RequestBodyTooLargeException tooLargeException) {
            return ResponseEntity.status(413).body(errorBody(tooLargeException.getMessage()).asJson());
        } catch (IOException ioException) {
            return ResponseEntity.status(400).body(errorBody("Invalid request").asJson());
        }
        return requestUtil.createJsonResponseEntity(restController.execute(request));
    }

    /**
     * This runs before the Request/Response/Processor pipeline even starts (the body couldn't
     * even be read), so there's no real request field to point at - a deliberate, synthetic
     * violation instead, same mechanism as every other dcentb error body.
     */
    private static JsonValue errorBody(String description) {
        JsonValue instance = JsonObject.EMPTY.put("body", true).jsonValue();
        JsonSchema schema = ApiErrorResponses.constFail(JsonArray.EMPTY, "body", JsonValue.FALSE, description);
        return ApiErrorResponses.respond(0, instance, schema).get("body");
    }
}