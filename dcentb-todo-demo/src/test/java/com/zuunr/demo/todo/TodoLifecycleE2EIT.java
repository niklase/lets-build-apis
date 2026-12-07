package com.zuunr.demo.todo;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Dialog;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "*E2EIT.java" (not "*Test.java"): a real browser driven against a real, fully running app
 * and a real MongoDB - picked up by Failsafe on "mvn verify", same as every other *IT.java,
 * never by a plain "mvn test". See the full-CRUD-HTML-UI design, section 17.
 * <p>
 * One happy-path lifecycle, exercising the pieces a JVM-level unit test can't (real DOM
 * cloning, event delegation, the custom json-enc htmx extension, HX-Redirect navigation):
 * log in (api-key form, not Auth0 - see the design doc's note on why Auth0 E2E coverage is a
 * separate, storageState-gated suite, not this routinely-run one) -&gt; create a todo with one
 * nested "subtasks" row -&gt; see it in the list -&gt; edit it (add a second row, remove the
 * first - proving the "DOM-encounter order, not sorted by index" rule) -&gt; confirm the
 * change -&gt; delete it -&gt; confirm it's gone.
 * <p>
 * Uses a dedicated Mongo database so repeated runs never collide with, or depend on, any
 * other data - the test's own delete step leaves no todo behind; the provisioned api-keys
 * collection is harmlessly idempotent across runs, same as any other dcentb deployment.
 */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dcentb.mongodb.db=todo-demo-e2e-test")
class TodoLifecycleE2EIT {

    private static final String MONGO_CONNECTION = "mongodb://admin:adminpassword@localhost:27017/?authSource=admin";
    private static final String MONGO_DB = "todo-demo-e2e-test";

    @Value("${local.server.port}")
    private int port;

    private static Playwright playwright;
    private static Browser browser;
    private BrowserContext context;
    private Page page;
    private String baseUrl;

    @BeforeAll
    static void launchBrowser() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
    }

    @AfterAll
    static void closeBrowser() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    void newPage() {
        baseUrl = "http://localhost:" + port;
        context = browser.newContext();
        page = context.newPage();
        page.onDialog(Dialog::accept); // the Delete button's hx-confirm triggers a native confirm()
    }

    @AfterEach
    void closeContext() {
        if (context != null) {
            context.close();
        }
    }

    /** Scoped to the create/edit form's own submit button - the page header also carries a "Log out" button of the same type. */
    private static final String FORM_SUBMIT = "#form-page button[type=submit]";

    @Test
    void createEditDeleteLifecycle() {
        dropStaleTodos(); // a clean slate regardless of what an earlier, interrupted run left behind
        String apiKey = aliceApiKey();
        logIn(apiKey);

        page.navigate(baseUrl + "/todos/new");
        page.fill("input[name='title']", "Buy oat milk");
        page.click("[data-action='add-row']");
        page.fill("input[name='subtasks[0][title]']", "Check expiry");
        page.click(FORM_SUBMIT);
        // Excludes "new" specifically: unlike the edit-submit wait below, the *current* URL
        // here (still "/todos/new" until the redirect actually lands) already matches a bare
        // ".*/todos/[^/]+$" pattern, so waitForURL would return instantly without ever
        // actually waiting for the real post-submit navigation.
        page.waitForURL(Pattern.compile(".*/todos/(?!new$)[^/]+$"));
        assertTrue(page.content().contains("Buy oat milk"));

        page.navigate(baseUrl + "/todos");
        assertTrue(page.content().contains("Buy oat milk"));

        page.click("a:has-text('Edit')");
        page.waitForURL(Pattern.compile(".*/edit$"));
        page.fill("input[name='title']", "Buy oat milk (2L)");
        page.click("[data-action='add-row']");
        page.fill("input[name='subtasks[1][title]']", "Compare brands");
        page.locator("button[data-action='remove-row']").first().click(); // removes the "Check expiry" row
        page.click(FORM_SUBMIT);
        page.waitForURL(Pattern.compile(".*/todos/[^/]+$"));
        String itemPage = page.content();
        assertTrue(itemPage.contains("Buy oat milk (2L)"));
        assertTrue(itemPage.contains("Compare brands"));
        assertFalse(itemPage.contains("Check expiry")); // proves DOM-encounter order, not the stale index name

        page.click("button:has-text('Delete')");
        page.waitForURL(Pattern.compile(".*/todos$"));
        assertTrue(page.content().contains("no items"));
    }

    /** The login page itself suppresses the header's "Log out" button (layout.ftlh's "showLogout"), so this is unambiguous. */
    private void logIn(String apiKey) {
        page.navigate(baseUrl + "/ui/login");
        page.fill("input[name='apiKey']", apiKey);
        page.click("button[type=submit]");
        page.waitForURL(baseUrl + "/ui");
    }

    /** ApiKeyProvisioner writes this at application startup - read it straight back from Mongo. */
    private String aliceApiKey() {
        try (MongoClient client = MongoClients.create(MONGO_CONNECTION)) {
            Document apiKeyDoc = client.getDatabase(MONGO_DB).getCollection("api-keys")
                    .find(Filters.eq("userId", "alice")).first();
            return apiKeyDoc.getString("_id");
        }
    }

    private void dropStaleTodos() {
        try (MongoClient client = MongoClients.create(MONGO_CONNECTION)) {
            client.getDatabase(MONGO_DB).getCollection("todos").deleteMany(Filters.empty());
        }
    }
}
