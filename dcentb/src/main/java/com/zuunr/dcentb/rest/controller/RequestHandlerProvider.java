package com.zuunr.dcentb.rest.controller;

import com.zuunr.api.openapi.OpenApiDocumentValidator;
import com.zuunr.dcentb.rest.Request;
import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.processor.accesscontrol.ApiKeyProvisioner;
import com.zuunr.dcentb.rest.processor.accesscontrol.OidcUserProvisioner;
import com.zuunr.dcentb.rest.processor.accesscontrol.JwtSecretProvisioner;
import com.zuunr.dcentb.rest.requesthandler.basic.MethodNotAllowedRequestHandler;
import com.zuunr.dcentb.rest.requesthandler.basic.NotFoundRequestHandler;
import com.zuunr.dcentb.rest.util.CollectionNameProvider;
import com.zuunr.dcentb.schema.MultiFileOpenApiDocumentAssembler;
import com.zuunr.dcentb.schema.XDcentbDocumentValidator;
import com.zuunr.json.JsonArray;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class RequestHandlerProvider {

    private static final RequestHandlerHandle _404_HANDLE = new RequestHandlerHandle(new NotFoundRequestHandler(), JsonObject.EMPTY);
    private static final RequestHandlerHandle _405_HANDLE = new RequestHandlerHandle(new MethodNotAllowedRequestHandler(), JsonObject.EMPTY);

    private PathConfigMapper pathConfigMapper;

    @Autowired
    public RequestHandlerProvider(
            @Value("${dcentb.openapi.file:classpath:demo.openapi.json}") Resource resource,
            @Value("${dcentb.mongodb.connection:mongodb://admin:adminpassword@localhost:27017/?authSource=admin}") String mongodbConnectionString,
            @Value("${dcentb.mongodb.db:}") String databaseName,
            // A JSON array of {name, openIdConnectUrl, audience, clientId, clientSecret,
            // redirectUri, browserLogin, userProvisioning:{collection,claim}} entries - one per
            // externally configured "openIdConnect" security scheme. Never checked in with real
            // secrets - see applyExternalOidcSchemes and dcentb/docs/oidc-providers-tutorial.md.
            @Value("${dcentb.oidc.schemes-json:[]}") String oidcSchemesJson
    ) throws IOException {
        this(
                MultiFileOpenApiDocumentAssembler.assemble(resource),
                JsonObject.EMPTY
                        .put("connection", mongodbConnectionString)
                        .put("db", databaseName),
                JsonValueFactory.create(oidcSchemesJson).getJsonArray()
        );
    }

    public RequestHandlerProvider(JsonObject openApiDocument) {
        this(openApiDocument, JsonObject.EMPTY, JsonArray.EMPTY);
    }

    public RequestHandlerProvider(JsonObject openApiDocument, JsonObject mongoDbConfig) {
        this(openApiDocument, mongoDbConfig, JsonArray.EMPTY);
    }

    public RequestHandlerProvider(JsonObject openApiDocument, JsonObject mongoDbConfig, JsonArray oidcSchemes) {
        OpenApiDocumentValidator.validate(openApiDocument.jsonValue());
        XDcentbDocumentValidator.validate(openApiDocument);
        JsonObject configuredDocument = applyExternalMongoConfig(openApiDocument, mongoDbConfig);
        configuredDocument = applyExternalOidcSchemes(configuredDocument, oidcSchemes);
        // Synthesized *before* EffectiveOpenApiDoc, unlike withHtmlUiPaths below: "/new"/
        // "/edit" resolve to the same *real*, already-declared logical collection as the path
        // they're derived from (EffectiveOpenApiDoc.collectionNameFromPath/CollectionNameProvider
        // both know to strip that suffix first), so running this first lets EffectiveOpenApiDoc
        // bake "x-dcentb.mongodb.collection" onto these synthetic GETs too - EditFormRequestHandler
        // reuses the same generic Mongo-read processors ReadItemRequestHandler does, and those
        // read that field directly off the operation's own config.
        configuredDocument = withCrudFormPathsAndActions(configuredDocument);
        JsonObject effectiveDocument = configuredDocument.as(EffectiveOpenApiDoc.class).getJsonValue().getJsonObject();
        // Synthesized *after* EffectiveOpenApiDoc: these are framework pages, not Mongo-backed
        // collections, so they must never go through its per-path "x-dcentb.collections.<name>.
        // dbSchema" validation - see html-ui-rendering-design.md sections 2 and 8.
        effectiveDocument = withHtmlUiPaths(effectiveDocument);
        effectiveDocument = effectiveDocument.as(EffectiveXUi.class).getJsonValue().getJsonObject();
        new ApiKeyProvisioner().provision(effectiveDocument);
        new JwtSecretProvisioner().provision(effectiveDocument);
        new OidcUserProvisioner().provision(effectiveDocument);
        pathConfigMapper = setupPathConfigMapper(effectiveDocument);
    }

    private static final String[] HTML_UI_PATHS = {"/ui", "/ui/login", "/ui/logout"};

    /**
     * "/ui" (the dashboard), "/ui/login" and "/ui/logout" (sections 2 and 8). "/ui"'s
     * response schema carries its own "x-ui.properties" so EffectiveXUi completes it the
     * same as any declared path; the login/logout operations need no schema at all - their
     * handlers are hand-written pages that never go through ValueRenderer (see
     * Processor.HTML_ALREADY_RENDERED).
     */
    private static JsonObject withHtmlUiPaths(JsonObject document) {
        JsonObject paths = document.get("paths", JsonObject.EMPTY).getJsonObject();
        JsonArray browserLoginSchemeNames = document.get(JsonArray.of(Processor.X_DCENTB, "oidc", "browserLoginSchemes"), JsonArray.EMPTY).getJsonArray();

        for (String reservedPath : HTML_UI_PATHS) {
            if (paths.containsKey(reservedPath)) {
                throw new IllegalStateException("\"" + reservedPath + "\" is reserved for the built-in HTML UI "
                        + "(see html-ui-rendering-design.md) and cannot also be declared as an API path.");
            }
        }
        for (JsonValue schemeNameValue : browserLoginSchemeNames) {
            String schemeName = schemeNameValue.getString();
            for (String reservedPath : new String[]{"/ui/login/" + schemeName, "/ui/callback/" + schemeName}) {
                if (paths.containsKey(reservedPath)) {
                    throw new IllegalStateException("\"" + reservedPath + "\" is reserved for the built-in HTML UI "
                            + "(see html-ui-rendering-design.md) and cannot also be declared as an API path.");
                }
            }
        }

        JsonObject dashboardItemSchema = JsonObject.EMPTY
                .put("type", "object")
                .put("properties", JsonObject.EMPTY
                        .put("name", JsonObject.EMPTY.put("type", "string"))
                        .put("href", JsonObject.EMPTY.put("type", "string"))
                        .put("displayName", JsonObject.EMPTY.put("type", "object")));

        JsonObject dashboardResponseSchema = JsonObject.EMPTY
                .put("type", "object")
                .put("x-ui", JsonObject.EMPTY.put("properties", JsonArray.of(JsonObject.EMPTY
                        .put("name", "collections")
                        .put("displayName", JsonObject.EMPTY.put("en_US", "Collections")))))
                .put("properties", JsonObject.EMPTY
                        .put("collections", JsonObject.EMPTY.put("type", "array").put("items", dashboardItemSchema)));

        JsonObject dashboardOperation = JsonObject.EMPTY
                .put("summary", "Collections")
                .put("responses", JsonObject.EMPTY.put("200", JsonObject.EMPTY
                        .put("content", JsonObject.EMPTY.put("application/json", JsonObject.EMPTY.put("schema", dashboardResponseSchema)))));

        JsonObject browserLoginPaths = JsonObject.EMPTY;
        for (JsonValue schemeNameValue : browserLoginSchemeNames) {
            String schemeName = schemeNameValue.getString();
            browserLoginPaths = browserLoginPaths
                    .put("/ui/login/" + schemeName, JsonObject.EMPTY
                            .put("get", JsonObject.EMPTY.put("summary", "Log in with " + schemeName).jsonValue()).jsonValue())
                    .put("/ui/callback/" + schemeName, JsonObject.EMPTY
                            .put("get", JsonObject.EMPTY.put("summary", schemeName + " login callback").jsonValue()).jsonValue());
        }

        paths = paths
                .put("/ui", JsonObject.EMPTY.put("get", dashboardOperation.jsonValue()))
                .put("/ui/login", JsonObject.EMPTY
                        .put("get", JsonObject.EMPTY.put("summary", "Log in").jsonValue())
                        .put("post", JsonObject.EMPTY.put("summary", "Log in").jsonValue()))
                .put("/ui/logout", JsonObject.EMPTY.put("post", JsonObject.EMPTY.put("summary", "Log out").jsonValue()))
                .putAll(browserLoginPaths);

        return document.put("paths", paths.jsonValue());
    }

    /**
     * "GET .../new" (an empty create form) for every declared collection path that has a
     * "post"; "GET .../{id}/edit" (a pre-filled edit form) for every declared item path that
     * has a "patch" or "put" - derived purely from what the user's own spec already
     * declares, unlike "/ui"'s fixed literal list (see the full-CRUD-HTML-UI design). Run
     * *before* {@code EffectiveOpenApiDoc} (unlike {@code withHtmlUiPaths}): these synthetic
     * GETs resolve to the same real, already-declared logical collection as the path they're
     * derived from, so letting {@code EffectiveOpenApiDoc} see them too is what bakes
     * "x-dcentb.mongodb.collection" onto them - needed since {@code EditFormRequestHandler}
     * reuses the same generic Mongo-read processors {@code ReadItemRequestHandler} does.
     * <p>
     * Each synthetic GET also gets the real write operation's own "requestBody" copied onto
     * it verbatim (so {@code EffectiveXUi}, which runs last, completes its "x-ui.properties"
     * exactly like any other request-body schema - see {@code FormModelBuilder}), plus a
     * marker, "x-dcentb-form": "post"|"patch"|"put", naming which method the rendered form
     * must actually submit as ({@code HtmlViewModelBuilder} has no other way to tell "this GET
     * renders a form" apart from an ordinary read). The synthetic edit GET also borrows the
     * real "GET &lt;item&gt;" operation's own "x-dcentb.accessControl" block (see
     * {@link #formPageOperation}) - needed because {@code EditFormRequestHandler} reuses that
     * same read pipeline, and {@code PreOperationAccessController} gates purely on the
     * *operation's own* accessControl, never anything collection-level.
     * <p>
     * Also bakes in, per logical collection, which write methods actually exist -
     * {@code x-dcentb.collections.<name>.availableActions: {"create", "edit", "delete"}} -
     * the same "resolve once, write it back explicitly" idiom {@link EffectiveOpenApiDoc}
     * already uses for "dbCollection". This is *not* derivable from a single operation's own
     * per-operation config later: {@link #setupPathConfigMapper} strips "paths" entirely
     * before building each operation's config, so "does a PATCH also exist on this
     * collection" is otherwise invisible from, say, the GET-collection operation's own config
     * - but "x-dcentb.collections.&lt;name&gt;" survives into every operation's config exactly like
     * "permissions"/"ui" already do, so writing the flags there is what makes Edit/Delete
     * button visibility possible at render time. Guarded to only write onto collection names
     * that already have a real "x-dcentb.collections" entry at this point (every logical
     * collection the user's own spec declares) - "/ui"/"/ui/login"/etc. don't exist yet (added
     * by {@code withHtmlUiPaths}, which runs after this), so there's no risk of this loop
     * synthesizing a bogus "x-dcentb.collections.ui" entry that {@code CollectionsIndexBuilder}'s
     * dashboard loop would then wrongly list as a real collection.
     * <p>
     * Known, deliberate limitation: an item whose id happens to literally be "new" (on a
     * collection with a "post") or "edit" (as the last path segment) becomes unreachable via
     * "GET &lt;collection&gt;/new" / ".../{id}/edit" - the literal synthetic path always wins
     * over the "{id}" wildcard in {@link PathConfigMapper}. Not checked for at startup (unlike
     * "/ui"'s reserved-path collisions): there's no spec-level declaration to detect, since
     * this only collides with a *runtime data value*, not something the author wrote.
     */
    private static JsonObject withCrudFormPathsAndActions(JsonObject document) {
        JsonObject paths = document.get("paths", JsonObject.EMPTY).getJsonObject();
        JsonObject existingCollections = document.get(JsonArray.of(Processor.X_DCENTB, "collections"), JsonObject.EMPTY).getJsonObject();
        JsonObject newPaths = JsonObject.EMPTY;
        Map<String, boolean[]> actionsByCollection = new LinkedHashMap<>(); // [create, edit, delete]

        for (String path : paths.keySet()) {
            JsonObject operations = paths.get(path).getJsonObject();
            boolean isItemPath = path.matches(".*/\\{[^}]+\\}$");
            String collectionName = CollectionNameProvider.getCollectionName(JsonObject.EMPTY.put("path", path));

            if (existingCollections.containsKey(collectionName)) {
                boolean[] actions = actionsByCollection.computeIfAbsent(collectionName, name -> new boolean[3]);
                actions[0] |= operations.containsKey("post");
                actions[1] |= operations.containsKey("patch") || operations.containsKey("put");
                actions[2] |= operations.containsKey("delete");
            }

            if (!isItemPath && operations.containsKey("post")) {
                String newItemPath = path + "/new";
                if (!paths.containsKey(newItemPath)) {
                    newPaths = newPaths.put(newItemPath, JsonObject.EMPTY
                            .put("get", formPageOperation("New", operations.get("post").getJsonObject(), "post", null)).jsonValue());
                }
            }
            if (isItemPath && (operations.containsKey("patch") || operations.containsKey("put"))) {
                String editPath = path + "/edit";
                if (!paths.containsKey(editPath)) {
                    String targetMethod = operations.containsKey("patch") ? "patch" : "put";
                    JsonObject readOperation = operations.get("get", JsonValue.NULL).getJsonObject();
                    newPaths = newPaths.put(editPath, JsonObject.EMPTY
                            .put("get", formPageOperation("Edit", operations.get(targetMethod).getJsonObject(), targetMethod, readOperation)).jsonValue());
                }
            }
        }

        JsonObject updatedDocument = document.put("paths", paths.putAll(newPaths).jsonValue());
        for (Map.Entry<String, boolean[]> entry : actionsByCollection.entrySet()) {
            boolean[] actions = entry.getValue();
            JsonObject availableActions = JsonObject.EMPTY
                    .put("create", actions[0]).put("edit", actions[1]).put("delete", actions[2]);
            updatedDocument = updatedDocument.put(
                    JsonArray.of(Processor.X_DCENTB, "collections", entry.getKey(), "availableActions"),
                    availableActions.jsonValue());
        }
        return updatedDocument;
    }

    /**
     * "required" is deliberately stripped off the copied requestBody: {@code
     * OASRequestDeserializer} (reused as part of {@code EditFormRequestHandler}'s read
     * pipeline) calls into {@code OAS3Deserializer}, which throws a missing-body error for
     * *any* operation whose requestBody is "required": true and has no body - with no
     * method-awareness at all, so a bare "GET .../edit" would otherwise 400 on exactly the
     * requestBody its real PATCH/PUT declares as required. Dropping "required" here is safe:
     * this copy only exists for rendering a form (EffectiveXUi's "x-ui.properties"
     * completion, and FormModelBuilder reading it later) - the real POST/PATCH/PUT operation's
     * own, untouched requestBody still enforces "required" on the actual write.
     * <p>
     * "readOperation" (only for the edit path - null for create) is the real "GET &lt;item&gt;"
     * operation at the same path; its own "x-dcentb.accessControl" is copied onto this
     * synthetic GET verbatim, since {@code EditFormRequestHandler} reuses that exact read
     * pipeline and {@code PreOperationAccessController}/{@code RequestAccessController}/
     * {@code CurrentStateAccessController} all gate purely on *this operation's own*
     * "x-dcentb.accessControl.permissionSchemas" - without this copy every permission would be
     * denied on the synthetic GET regardless of {@code FormAccessController}'s own coarse
     * check already having approved the caller.
     */
    private static JsonValue formPageOperation(String summary, JsonObject targetOperation, String targetMethod, JsonObject readOperation) {
        JsonObject operation = JsonObject.EMPTY.put("summary", summary).put("x-dcentb-form", targetMethod);
        JsonObject requestBody = targetOperation.get("requestBody", JsonValue.NULL).getJsonObject();
        if (requestBody != null) {
            operation = operation.put("requestBody", requestBody.remove("required").jsonValue());
        }
        if (readOperation != null) {
            JsonValue accessControl = readOperation.get(JsonArray.of(Processor.X_DCENTB, "accessControl"));
            if (accessControl != null) {
                operation = operation.put(JsonArray.of(Processor.X_DCENTB, "accessControl"), accessControl);
            }
        }
        return operation.jsonValue();
    }

    /**
     * Merges the externally-supplied (Spring property) connection string/database name
     * into the document's top-level "x-dcentb.mongodb", falling back to whatever the
     * document already declares there itself. This is deployment configuration, not a
     * default derived from the document's own structure - see {@link EffectiveOpenApiDoc}
     * for everything else (collection names, collectionSchemas).
     */
    private static JsonObject applyExternalMongoConfig(JsonObject openApiDocument, JsonObject mongoConfig) {

        JsonObject globalMongoConfig = openApiDocument.get("x-dcentb", JsonObject.EMPTY).get("mongodb", JsonObject.EMPTY).getJsonObject();
        JsonValue globalConnection = globalMongoConfig.get("connection", JsonValue.NULL);
        JsonValue globalDb = globalMongoConfig.get("db", JsonValue.NULL);
        String connectionString = mongoConfig.get("connection", globalConnection).getString();
        String databaseName = mongoConfig.get("db", JsonValue.NULL).getString();
        if (databaseName == null || databaseName.isEmpty()) {
            databaseName = globalDb.getString();
        }

        return openApiDocument
                .put(JsonArray.of(Processor.X_DCENTB, "mongodb", "connection"), connectionString)
                .put(JsonArray.of(Processor.X_DCENTB, "mongodb", "db"), databaseName);
    }

    /**
     * One entry per externally configured *security scheme* (not per "provider" - a single
     * tenant/issuer can legitimately need more than one scheme, e.g. one for machine-to-machine
     * access tokens and a separate one, with a different audience, for browser-login ID tokens -
     * see dcentb/docs/oidc-providers-tutorial.md). Each fully-configured entry becomes its own
     * "components.securitySchemes.&lt;name&gt;" - this is deliberately a list, not a single
     * hardcoded scheme, so e.g. an Auth0 browser-login scheme and an Entra On-Behalf-Of resource
     * scheme can both be wired up via deployment config at once, with no new Java code per
     * provider.
     * <p>
     * A given entry is only wired up at all once it's fully configured, so every existing
     * deployment/test that passes an empty array is completely unaffected. This matters beyond
     * "unused code": every declared openIdConnect scheme gets a live OIDC discovery fetch the
     * moment AuthenticationProcessor is built for any protected operation (see its constructor),
     * so an incomplete entry checked into the document would break every authenticated request,
     * not just its own login. Secrets in particular must never live in the checked-in OpenAPI
     * document either way.
     * <p>
     * "browserLogin": true additionally registers that scheme's own "/ui/login/&lt;name&gt;" +
     * "/ui/callback/&lt;name&gt;" routes (see withHtmlUiPaths, which reads the
     * "x-dcentb.oidc.browserLoginSchemes" list written here) and stores its clientSecret/
     * redirectUri under "x-dcentb.oidc.&lt;name&gt;" - a plain resource-validation scheme (no
     * browser login, e.g. an OBO caller's access tokens) needs neither and is just the bare
     * openIdConnect scheme.
     */
    private static JsonObject applyExternalOidcSchemes(JsonObject openApiDocument, JsonArray oidcSchemes) {
        JsonObject document = openApiDocument;
        JsonArray browserLoginNames = JsonArray.EMPTY;

        for (JsonValue entryValue : oidcSchemes) {
            JsonObject entry = entryValue.getJsonObject();
            String name = entry.get("name", JsonValue.NULL).getString();
            String openIdConnectUrl = entry.get("openIdConnectUrl", JsonValue.NULL).getString();
            boolean browserLogin = Boolean.TRUE.equals(entry.get("browserLogin", JsonValue.FALSE).getBoolean());
            String clientId = entry.get("clientId", JsonValue.NULL).getString();
            String clientSecret = entry.get("clientSecret", JsonValue.NULL).getString();
            String redirectUri = entry.get("redirectUri", JsonValue.NULL).getString();
            // Browser login verifies an ID token, whose "aud" the OIDC spec fixes to equal the
            // client_id - not an independently configurable value, unlike a plain resource
            // scheme's own "audience" (e.g. an OBO caller's App ID URI), which has no client_id.
            String audience = browserLogin ? clientId : entry.get("audience", JsonValue.NULL).getString();

            if (isBlank(name) || isBlank(openIdConnectUrl)
                    || (browserLogin && (isBlank(clientId) || isBlank(clientSecret) || isBlank(redirectUri)))) {
                continue;
            }

            JsonObject schemeExtras = JsonObject.EMPTY;
            if (!isBlank(audience)) {
                schemeExtras = schemeExtras.put("audience", audience);
            }
            JsonObject userProvisioning = entry.get("userProvisioning", JsonObject.EMPTY).getJsonObject();
            if (!userProvisioning.isEmpty()) {
                schemeExtras = schemeExtras.put("userProvisioning", userProvisioning.jsonValue());
            }
            JsonObject scheme = JsonObject.EMPTY.put("type", "openIdConnect").put("openIdConnectUrl", openIdConnectUrl);
            if (!schemeExtras.isEmpty()) {
                scheme = scheme.put(Processor.X_DCENTB, schemeExtras.jsonValue());
            }
            document = document.put(JsonArray.of("components", "securitySchemes", name), scheme.jsonValue());

            if (browserLogin) {
                document = document
                        .put(JsonArray.of(Processor.X_DCENTB, "oidc", name, "clientSecret"), clientSecret)
                        .put(JsonArray.of(Processor.X_DCENTB, "oidc", name, "redirectUri"), redirectUri);
                browserLoginNames = browserLoginNames.add(name);
            }
        }

        if (!browserLoginNames.isEmpty()) {
            document = document.put(JsonArray.of(Processor.X_DCENTB, "oidc", "browserLoginSchemes"), browserLoginNames.jsonValue());
        }
        return document;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static PathConfigMapper setupPathConfigMapper(JsonObject openApiDocument) {
        PathConfigMapper pathConfigMapper = new PathConfigMapper();
        JsonObject paths = openApiDocument.get("paths").getJsonObject();
        JsonObject openApiDocumentWithoutPaths = openApiDocument.remove("paths");
        for (String path : paths.keySet()) {
            JsonObject operationsPerMethod = paths.get(path).getJsonObject();
            for (String method : operationsPerMethod.keySet()) {

                // Create a config that can be used for caching
                JsonObject config = openApiDocumentWithoutPaths
                        .put("method", method)
                        .put("path", path)
                        .put("operation", operationsPerMethod.get(method))
                        .put("components", openApiDocument.get("components", JsonObject.EMPTY).getJsonObject());

                pathConfigMapper.addConfigForPathAndMethod(
                        path,
                        method,
                        config.jsonValue()
                );
            }
        }
        return pathConfigMapper;
    }

    public RequestHandlerHandle getRequestHandlerHandle(JsonObject request) {
        return getRequestHandlerHandle(Request.of(request));
    }

    public RequestHandlerHandle getRequestHandlerHandle(Request request) {
        RequestHandlerHandle handle = getRequestHandlerHandle(request.getURI().getPath(), request.getMethod());
        return handle;
    }

    private RequestHandlerHandle getRequestHandlerHandle(String path, String method) {
        try {
            JsonObject operationConfigAndBicatch = pathConfigMapper.getConfig(path, method.toLowerCase());
            JsonValue operationConfigJsonValue = operationConfigAndBicatch.get("config");
            RequestHandlerConfig operationConfig = operationConfigJsonValue.as(RequestHandlerConfig.class);
            JsonObject pathParams = operationConfigAndBicatch.get("pathParams", JsonObject.EMPTY).getJsonObject();
            JsonObject bicatch = JsonObject.EMPTY.put("pathParameters", pathParams);
            return new RequestHandlerHandle(operationConfig.getRequestHandler(), bicatch);
        } catch (MethodNotFoundException e) {
            return _405_HANDLE;
        } catch (PathNotFoundException e) {
            return _404_HANDLE;
        }
    }
}