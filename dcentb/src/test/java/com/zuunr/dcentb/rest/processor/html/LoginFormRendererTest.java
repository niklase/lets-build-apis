package com.zuunr.dcentb.rest.processor.html;

import com.zuunr.dcentb.rest.html.TestFreemarker;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValueFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginFormRendererTest {

    @Test
    @DisplayName("renders the login form, already final HTML, with no further processing needed")
    void rendersLoginForm() {
        JsonObject context = JsonObject.EMPTY.put("request", JsonObject.EMPTY.put("uri", "/ui/login?next=%2Ftodos"));

        JsonObject result = new LoginFormRenderer(JsonValueFactory.create("{}"), TestFreemarker.renderer()).process(context);

        assertTrue(result.get("htmlAlreadyRendered").getBoolean());
        assertTrue(result.get("unrestrictedAccess").getBoolean());
        JsonObject response = result.get("response").getJsonObject();
        assertEquals(200, response.get("status").getInteger());
        assertEquals("text/html; charset=utf-8", response.get("headers").get("content-type").getJsonArray().get(0).getString());
        assertTrue(response.get("body").getString().contains("name=\"next\" value=\"/todos\""));
    }

    @Test
    @DisplayName("an unsafe next is replaced with the dashboard, never echoed back")
    void unsafeNextIsReplaced() {
        JsonObject context = JsonObject.EMPTY.put("request", JsonObject.EMPTY.put("uri", "/ui/login?next=https%3A%2F%2Fevil.example"));

        JsonObject result = new LoginFormRenderer(JsonValueFactory.create("{}"), TestFreemarker.renderer()).process(context);

        String body = result.get("response").getJsonObject().get("body").getString();
        assertTrue(body.contains("name=\"next\" value=\"/ui\""));
        assertTrue(!body.contains("evil.example"));
    }
}
