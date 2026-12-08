package com.zuunr.demo.students;

import com.zuunr.dcentb.rest.Request;
import com.zuunr.dcentb.rest.controller.Controller;
import com.zuunr.dcentb.rest.controller.OpenApiExampleAugmenter;
import com.zuunr.dcentb.rest.controller.RequestHandlerProvider;
import com.zuunr.dcentb.rest.controller.SystemApiClient;
import com.zuunr.dcentb.rest.requesthandler.DcentbGivenWhenThenTester;
import com.zuunr.dcentb.rest.util.BackendTime;
import com.zuunr.dcentb.spring.DcentbApplicationContextHolder;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.jsontester.GivenWhenThenTesterBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.support.StaticApplicationContext;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Stream;

/**
 * This module's own end-to-end test suite, built on the exact same DcentbGivenWhenThenTester/
 * OpenApiExampleAugmenter harness dcentb's own ControllerIT uses - reused here via dcentb's
 * test-jar (see dcentb-students-demo/pom.xml) rather than duplicated.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ControllerIT extends DcentbGivenWhenThenTester {


    static {
        BackendTime.setNow(1785420000000L); // 2026-07-30 14:00:00
    }

    private final OpenApiExampleAugmenter exampleAugmenter = new OpenApiExampleAugmenter();

    /*
     * This method implementation may be copied as-is to any other subclass of GivenWhenThenBaseTester
     */
    static Stream<Path> testFiles() throws Exception {
        return testFiles((Class<? extends GivenWhenThenTesterBase>) new Object() {
        }.getClass().getEnclosingClass()); // NOSONAR
    }

    /*
     * This method implementation and annotations may be copied as-is to any other subclass of GivenWhenThenBaseTester
     */
    @DisplayName("Run test for each JSON file")
    @ParameterizedTest(name = "{index} => JSON file: {0}")
    @MethodSource("testFiles")
    void  test(Path testsFolderPath) throws Exception {
        executeTest(testsFolderPath);
    }

    RequestHandlerProvider requestHandlerProvider;

    @Override
    public void doGiven(JsonValue given) {
        super.doGiven(given);
        exampleAugmenter.initIfAbsent(rawConfig);
        requestHandlerProvider = new RequestHandlerProvider(config);

        // students.ItemDecorator embeds a referenced teacher via SystemApiClient (real REST
        // round-trip, SUPERUSER-authorized, nothing mocked - see docs/no-direct-db-access-from-app-code.md).
        // SystemApiClient is only ever looked up lazily inside a decorator/TaskProcessor's
        // process(), never at construction time (see SystemApiClient's Javadoc), so it's safe to
        // wire this up per test case, after requestHandlerProvider already exists, with no
        // circular-dependency concern - exactly mirroring how a real Spring-booted app wires it,
        // just without booting all of Spring for this test harness.
        Controller controller = new Controller(requestHandlerProvider);
        SystemApiClient systemApiClient = new SystemApiClient(controller);
        StaticApplicationContext applicationContext = new StaticApplicationContext();
        applicationContext.getBeanFactory().registerSingleton("systemApiClient", systemApiClient);
        applicationContext.refresh();
        new DcentbApplicationContextHolder().setApplicationContext(applicationContext);
    }

    @AfterAll
    void writeOpenApiDocumentWithExamples() throws IOException {
        exampleAugmenter.writeToFile(Paths.get("target", "generated-openapi", "students-demo.openapi.with-examples.json"));
    }

    @Override
    public JsonValue doWhen(JsonValue given) {

        if (given.get("body", JsonValue.NULL).isJsonObject()) {
            given = given.getJsonObject().put("body", given.get("body").asJson()).jsonValue();
        }
        Request<Object> request = Request.of(given.getJsonObject());
        return requestHandlerProvider
                .getRequestHandlerHandle(request).runRequestHandler(request)
                .asJsonObject()
                .jsonValue();
    }

    @Override
    protected void onTestCase(String description, JsonValue when, JsonObject whenMeta, JsonValue then, JsonObject thenMeta, JsonValue result) {
        boolean requestDocExample = whenMeta.get("docExample", JsonValue.of(true)).getBoolean();
        boolean responseDocExample = thenMeta.get("docExample", JsonValue.of(true)).getBoolean();
        exampleAugmenter.record(description, when.getJsonObject(), requestDocExample, result.getJsonObject(), responseDocExample);
    }

}
