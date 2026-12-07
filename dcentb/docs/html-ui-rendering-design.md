# Generic HTML/HTMX rendering for API resources — design (v1: read-only, v2: full CRUD)

Status: **implemented**, both v1 and v2. v1 scope (§1-9 below): read-only list and detail views
for every collection, plus a dashboard page listing all collections, and a cookie-based login for
browser navigation. v2 (§10-18): Create/Update/Delete, including nested object/array ("inline")
editing, a Django-Admin-inspired visual theme, and automated Playwright end-to-end tests — the
scope v1 explicitly deferred. Auth0 browser login (§8a) was added by a separate change after v1
shipped and is documented here for the first time.

Implementation: `rest/controller/EffectiveXUi.java` (the `x-ui` resolution pass), `rest/html/*`
(pure rendering/content-negotiation/cookie utilities, no Spring/Mongo dependency),
`rest/processor/html/*` (the processors wired into the request pipeline), `rest/requesthandler/
html/*` (the `/ui`, `/ui/login`, `/ui/logout` handlers). Tests: a unit test per class above
(`src/test/java/com/zuunr/dcentb/rest/{html,processor/html,controller}/`), plus manual end-to-end
verification against `dcentb-todo-demo` with a real MongoDB (see that demo's `todo-api.openapi.json`
for a worked `x-ui` example).

**HTML rendering is FreeMarker** (`src/main/resources/templates/html-ui/*.ftlh`), not hand-built
Java strings - `RenderTreeBuilder` turns a JSON value into a uniform, type-tagged node tree
(`{"type", "label", "value", "children", "isHref"}`), `HtmlViewModelBuilder` turns "config" (the
per-operation config every `Processor` already receives, the same `JsonValue` returned by
`pathConfigMapper.getConfig(path, method).get("config")` in `RequestHandlerProvider`) merged with
the live `requestContext` into a small, view-specific model built entirely in plain Java (so the
interesting logic - column/label/pagination computation - stays unit-testable without any template
engine involved), and `FreemarkerRenderer` renders that model through one of six fixed, generic
templates: `layout.ftlh` (the page shell macro), `value.ftlh` (the one recursive macro walking the
node tree - the only place "zero per-collection code" has to be actively preserved, since nothing
else in the template set is resource-specific), `item.ftlh` (detail view, also serves the `/ui`
dashboard), `collection.ftlh` (list view), `login.ftlh`, `error.ftlh`. Templates are named `.ftlh`,
not `.ftl`, specifically so FreeMarker's own `recognize_standard_file_extensions` setting (already
Spring Boot's default) gives every `${...}` interpolation automatic HTML escaping - there is no
`HtmlEscaper` equivalent to remember to call by hand anymore.

Everything here is driven by the OpenAPI document — no per-collection Java, matching how
`dbSchema`/`ItemDecorator`/`EffectiveOpenApiDoc` already work (see `README.md` and
`rest/controller/EffectiveOpenApiDoc.java`).

## 1. Where this hooks into the existing pipeline

Every request already flows through `RequestHandlerBase.processInternally`
(`rest/controller/RequestHandlerBase.java`): the operation's own `Processor[]` chain runs, then
`ResponseAccessController` filters the response body by the caller's permission, then the method
returns. The HTML renderer is one more processor, invoked **generically at that same point, for
every handler**, not per-collection:

```
... existing Processor[] chain ... → ResponseAccessController → [NEW] HtmlRenderingProcessor → return
```

It must run for both success and error responses (400/403/404), so a browser hitting a bad URL
gets a rendered page, not a raw JSON body with the wrong `Content-Type`.

### Trigger condition

Standard `Accept` header content negotiation (dcentb parses no request headers for negotiation
today — confirmed, nothing in the codebase reads `Accept`). Proposed rule, to avoid surprising any
existing JSON client:

- Render HTML only when `text/html` is present in `Accept` with a preference **at or above**
  `application/json`'s.
- `Accept: */*`, or no `Accept` header at all, **defaults to JSON** — the current, unchanged
  behavior. This matters because `curl`/Postman/existing integration tests all send `*/*` or
  nothing; none of them should silently start getting HTML back.
- A browser's own default navigation `Accept` header lists `text/html` first, so plain `<a href>`
  navigation and address-bar URLs work by default without the user doing anything.
- Per-operation opt-out: `x-dcentb.html.enabled: false`, for an endpoint that should never render
  as HTML even if asked.

## 2. The `/ui` dashboard page

### Path

Not `/index.html` or `/`. `HttpController` (`http/HttpController.java`) is a `@RestController`
with catch-all `**` mappings deliberately pinned at `@Order(Ordered.LOWEST_PRECEDENCE)` — i.e. it
runs **after** Spring Boot's own static-resource/welcome-page handling. Any app that ever has a
real file under `src/main/resources/static/`, or relies on Spring's default welcome-page behavior,
would have `/` or `/index.html` intercepted before dcentb's dispatcher ever saw the request —
fragile and app-dependent.

**Proposed: `/ui`.** Sibling to the existing `/swagger` convention (`http/SwaggerController.java`)
— `/swagger` is the machine/human API-docs page, `/ui` is the human data-browsing page. Short,
and not a path any real OpenAPI collection would plausibly declare.

### Wiring — a new, synthetic operation, not a bolted-on Spring controller

Unlike `/swagger` (a plain `@RestController` reading the raw spec file, entirely outside the
dcentb pipeline), `/ui` must go through the **same** `Controller` → `RequestHandlerProvider` →
`RequestHandlerHandle` → `RequestHandler` → `Processor[]` pipeline as every declared resource, so
it gets authentication, response filtering, and the HTML renderer for free, and so it respects
per-collection access control when deciding what to list.

1. `RequestHandlerProvider.setupPathConfigMapper` (`rest/controller/RequestHandlerProvider.java`)
   currently only registers paths found in the user's own `paths` object. It needs to synthesize
   one additional `GET /ui` entry (method/path/operation) before the document is handed to
   `EffectiveOpenApiDoc`/`EffectiveXUi` resolution, so it's indistinguishable from a declared path
   from that point on.
2. A new `RequestHandlerConfig` branch (`rest/controller/RequestHandlerConfig.java` currently
   dispatches purely on HTTP method + whether the path ends in `/{id}`) needs a marker on this
   synthetic operation to route it to a new `RequestHandler`, e.g. `CollectionsIndexRequestHandler`,
   instead of falling into the existing get-item/get-collection branches.
3. That handler's processor chain is small: `AuthenticationProcessor`, then one new processor that
   reads the already-resolved `x-dcentb.collections` map and builds `{"collections": [...]}`,
   **filtered to collections the caller's permission has a `GET`-collection `permissionSchemas`
   entry for** — reusing whatever `PermissionSchemasProvider`/`RequestAccessController` already
   does for per-collection permission checks, just invoked from a different spot, so the dashboard
   never links somewhere the same caller would get a 403 clicking through.
4. `ResponseAccessController` and `HtmlRenderingProcessor` are already generic (§1), so this
   handler gets both for free just by producing a normal `response` key.
5. A collection is **always listed**, even with no `x-dcentb.collections.<name>.ui.displayName`
   configured — falls back to the raw collection name. Label is cosmetic only, never gates
   visibility (visibility is the permission check in step 3).

## 3. The `x-ui` schema extension

Every **object-typed JSON Schema** reachable from a 2xx response body — the root, every `$ref`
target, and every inline nested object — carries its own `x-ui`, scoped strictly to that schema's
own direct `properties`:

```json
"Teachers_item_v1": {
  "x-ui": {
    "properties": [
      {"name": "name", "displayName": {"sv_SE": "Namn", "en_US": "Name"}},
      {"name": "status", "displayName": {"sv_SE": "Status", "en_US": "Status"}}
    ]
  },
  "properties": {
    "classSummary": { "type": "object", "properties": { "...": "..." } },
    "teacherId": { "type": "string" },
    "name": { "type": "string" },
    "status": { "type": "string", "enum": ["ACTIVE", "INACTIVE"] },
    "meta": { "$ref": "#/components/schemas/Meta_item_v1" }
  }
}
```

A nested object like `classSummary` declares its **own** `x-ui.properties`
(`studentCount`/`atRiskCount`/...) — it never reaches up into the parent schema or down past its
own direct children. Each level of nesting is independently labelled/ordered.

Rules:

- **Order**: entries listed in `x-ui.properties` render first, in the given order. Any remaining
  property in that schema not mentioned is appended afterward, sorted **alphabetically by key**.
- **`displayName`** is a locale-keyed map (`sv_SE`, `en_US`, ...), optional per entry and per
  locale. No entry, or no match for the requested/default locale, falls back to the raw property
  key.
- A property listed in `x-ui.properties` but **absent from the actual (role-filtered) response
  body** for a given request is silently skipped, not an error — different permission roles see
  different field subsets (`ResponseAccessController`), and `x-ui.properties` describes the
  schema's full universe, not any one role's view of it.

## 4. "Effective x-ui" resolution — a new pass, same idiom as `EffectiveOpenApiDoc`

Computed once at startup (restart required on spec changes — already true of every other
`x-dcentb` default per the demo READMEs), mirroring how `EffectiveOpenApiDoc` bakes in
`dbCollection`/`collectionSchemas`:

- For every operation, for every 2xx response's `content.application/json.schema`, resolve `$ref`s
  recursively through the **whole reachable schema graph** (so a shared schema like
  `Meta_item_v1`, and inline nested objects like `classSummary`, are both visited).
- For each object-typed node visited, write back a **complete** `x-ui.properties`: the author's
  declared entries unchanged, then every remaining property key appended alphabetically with no
  `displayName` (the raw-key fallback happens at render time, not baked in here).
- Scope is exactly "2xx response bodies reachable from `paths`" — request bodies, non-2xx schemas,
  and `components/schemas` entries nothing references are left untouched, matching read-only v1.
- Needs cycle detection: a schema that references itself (directly or through a chain) must not
  send this resolution into infinite recursion. Low-probability for today's demo schemas, but a
  real correctness requirement for a general-purpose mechanism.

## 5. Collection-level display name

`x-dcentb.collections.<name>.ui` = `{"displayName": {"sv_SE": "...", "en_US": "..."}}` — same
locale-map shape and same fallback-to-raw-key rule as property-level `displayName`. Used by `/ui`
and any nav/breadcrumbs.

## 6. List view pagination/navigation — superseded, see §13

v1 shipped a client-side heuristic here ("Next" whenever `items.length == limit`, "Prev" disabled
at `offset == 0`), reading nothing from the response body itself. **Removed outright in v2, no
fallback** — see §13: every link a collection view shows now comes from the response body itself
(any `href`-shaped property anywhere, e.g. a root-level `next`/`best`), never a client-side guess.
A collection whose backend provides no such link now correctly shows no pagination controls at
all, rather than a guess that could be wrong.

## 7. HTMX wiring notes (read-only v1)

- No `HX-Request` header → full HTML document (shell + fragment). `HX-Request: true` (htmx sets
  this automatically on its own requests) → render just the fragment, for in-place swaps.
- Every htmx-issued request needs `Accept: text/html` explicitly, since htmx's own default is
  `*/*` — which, per §1's rule, would get **JSON** back and get dumped raw into the DOM on swap.
  Set `hx-headers='{"Accept":"text/html"}'` once on a top-level element (`<body>` or the page
  shell) — htmx inherits `hx-headers` down through descendants, so one declaration covers every
  nested `hx-get` on the page. This is an easy thing to get wrong in just one spot and silently
  ship broken; worth a lint/test rather than trusting every template author to remember it.

## 8. Auth for browser navigation — resolved: cookie-based session

Confirmed by reading `AuthenticationProcessor`/`ApiKeyAuthenticator`: today's auth is purely
header-based (`api-key` header, or `Authorization: Bearer` for the two JWT schemes), matched by
exact value against a Mongo `api-keys` collection — no hashing, no sessions, no cookie handling
anywhere in the codebase (confirmed, nothing touches `Cookie`/`Set-Cookie` today). A plain browser
navigation can't attach a custom header, so something new is needed. Decision: a cookie-based
session with a real login page, reusing the existing api-key credential and lookup as-is.

### New, deliberately unauthenticated paths

`GET /ui/login` and `POST /ui/login`, synthesized the same way as `/ui` (§2) but **without**
`AuthenticationProcessor` in their chain — they must be reachable with no credential at all. A
`POST /ui/logout` clears the cookie and redirects back to the login page.

- `GET /ui/login` renders a small, fixed, hand-written HTML form (one field: the api-key). This is
  the one page in the whole design that is *not* an instance of the generic schema-driven
  renderer — there's no JSON resource behind a login form, so it doesn't belong in the `x-ui`
  machinery any more than `/swagger`'s hand-written page does. It differs from `/swagger` only in
  that it's routed through the real pipeline (so it can set a cookie on success), not a bare Spring
  controller. (v2: `layout.ftlh`'s `page` macro takes a `showLogout` parameter, defaulting to
  `true` everywhere except this one page's own call site — showing a "Log out" link/button on the
  page where you aren't logged in yet makes no sense, and it also happens to be the only other
  `button[type=submit]` on that page, which collided with the login form's own submit button.)
- `POST /ui/login`'s body is a native HTML form submission — `application/x-www-form-urlencoded`,
  not JSON. Nothing in the pipeline parses that content type today (`OASRequestDeserializer`
  assumes JSON bodies); this needs one small, dedicated parser scoped to this one endpoint, not a
  general new content-type feature for the API.
- Validation reuses `ApiKeyAuthenticator` directly: build a requestContext with the submitted
  field as if it were the `api-key` header, and call the existing processor — zero duplicated
  Mongo-lookup logic. On success it already produces `authenticatedUser`; on failure it already
  produces the 401 `response`.
- On success: `303 See Other` to `/ui` (or `?next=<path>` if present — see risk below), with
  `Set-Cookie: dcentb-html-session=<the api-key>; HttpOnly; Secure; SameSite=Lax`. Reusing the raw
  api-key as the cookie value is deliberate for v1: it's the exact same secret already trusted
  today over a header, just carried differently, so this adds no new trust surface. A dedicated,
  shorter-lived session token decoupled from the underlying api-key is a reasonable v2 hardening
  step, not a v1 blocker.
- On failure: re-render the same form with an inline error (200, not 401 — standard practice, so a
  page refresh doesn't trigger the browser's "resubmit form?" prompt).

### Reading the cookie back

`ApiKeyAuthenticator` gets one new fallback: if the `api-key` header is absent **and** the request
negotiated for `text/html` (the same Accept-preference predicate the HTML renderer itself uses in
§1 — it needs to be one shared, stateless helper called from both places, not reimplemented twice,
since the two checks disagreeing would be a real bug), read `dcentb-html-session` from the `Cookie`
request header instead. JSON API behavior is unchanged in every case: no cookie is ever consulted
unless the request already asked for HTML. This also needs a small new utility — nothing parses the
`Cookie` header into individual name/value pairs anywhere in the codebase today.

### 401 vs. 403 in HTML mode

The generic `HtmlRenderingProcessor` (§1) special-cases `401` specifically: in HTML mode, rewrite
it to a `303` redirect to `/ui/login?next=<original path>` instead of rendering a 401 page — the
caller simply isn't authenticated yet, and login is one click away. `403` is different (authenticated,
but not permitted) and still gets an actual small rendered "forbidden" page, the same
hand-written-not-schema-driven way as the login page — redirecting *that* to login would just loop
forever, since logging in again doesn't grant a permission that was never there.

### Residual risks from this choice

- **Open redirect via `?next=`.** A login link crafted with `next=https://evil.example` would send
  a *successfully authenticated* user on to an attacker's page right after they type in their real
  credential. `next` must be validated as a same-origin relative path (starts with a single `/`, no
  scheme, no `//`) before it's ever used as a redirect target.
- **Login/logout CSRF is largely defused by `SameSite=Lax`, not by anything extra.** Lax cookies
  are withheld from cross-site POSTs entirely — only attached on top-level cross-site *GET*
  navigation — so a third-party page forging a cross-site `POST /ui/login` or `POST /ui/logout`
  simply won't carry the victim's existing cookie, and these two endpoints don't need a victim's
  cookie to begin with (login doesn't require being logged in; a forged logout without the cookie
  just fails harmlessly). Worth stating explicitly now because it's the reason v1 doesn't need a
  CSRF-token layer — and it's also why `SameSite=Lax` (not `None`) was chosen, not an incidental
  detail. Once a later version adds real state-changing forms (create/edit/delete), those will
  need to lean on the same property, so it's worth keeping that constraint intact rather than
  loosening it later without re-examining this.

## 8a. OIDC browser login (Auth0, Entra, ...) — added after v1, documented here

A second, OIDC-based login path alongside §8's cookie/api-key form, for deployments that
configure one or more entries in `dcentb.oidc.schemes-json` (`RequestHandlerProvider`'s
`applyExternalOidcSchemes`) — entirely opt-in: a given scheme, and the two routes below, only
exist in the effective document for an entry whose `openIdConnectUrl`/`clientId`/`clientSecret`
are all non-blank, so a deployment that configures none of them is completely unaffected. The
mechanism supports any number of OIDC schemes side by side (see
`docs/oidc-providers-tutorial.md` §1-2 for why this is a list keyed by security scheme, not a
single hardcoded provider) — only schemes with `"browserLogin": true` get the two routes below;
a plain resource-validation scheme (e.g. an Entra On-Behalf-Of caller's access tokens) gets
neither and needs no browser login at all.

- Two more synthetic, unauthenticated paths per browser-login scheme (added by `withHtmlUiPaths`
  alongside `/ui/login`): `GET /ui/login/<scheme>` (`OidcLoginRedirectRequestHandler`/
  `OidcLoginRedirectProcessor` — starts the OIDC redirect to that scheme's own login page) and
  `GET /ui/callback/<scheme>` (`OidcCallbackRequestHandler`/`OidcCallbackProcessor` — the OIDC
  redirect target, verifies the ID token and sets the same `dcentb-html-session` cookie §8
  already uses).
- Identity, not permissions: a verified ID token only proves *who* the caller is. Permissions come
  from a separate `x-dcentb.oidcUserGeneration`-provisioned `oidc-users` collection, looked up by
  whichever claim a given scheme's `userProvisioning.claim` names (`OidcUserProvisioner`) — the
  same `authenticatedUser.permissions` shape either login path ultimately produces, so every
  permission check elsewhere in this design (§2 step 3, the full-CRUD §11
  `FormAccessController`/`CollectionVisibility`) works identically regardless of which login path
  a given browser session took.
- `login.ftlh` gets one "Log in with `<scheme>`" button per configured browser-login scheme,
  alongside the existing api-key form — all remain available simultaneously; OIDC login is
  additive, not a replacement.
- See `docs/oidc-providers-tutorial.md` for the operator-facing setup walkthrough (secrets,
  redirect URI, provisioning config) — this section only covers how it fits into the rendering
  pipeline described elsewhere in this document.

## 9. Nested objects and array-of-objects rendering — resolved

One recursive "render a value" function, used everywhere a value is rendered (the detail view,
and each column of the list view):

- **scalar** → plain text (`—` for null/empty).
- **object** → a `<dl>`, one `<dt>`/`<dd>` pair per entry in *that object's own* resolved
  `x-ui.properties` (§3/§4 — nothing new).
- **array** → a `<ul>`, one `<li>` per element, each rendered by calling this same function on
  that element. An object element's `<dl>` nests inside its `<li>`.

Indentation falls out of ordinary nested-block CSS (`<ul>`/`<dl>` margin/padding); "this is another
element" falls out of the `<li>` bullet itself — no custom marker needed, and it's a free
accessibility win (screen readers announce list semantics, "list of 3 items", automatically).

This also answers §4's open question: the effective-`x-ui` walk **does** recurse into an array
property's `items` schema when it's an object, exactly like any nested object property — just
reached through the array wrapper instead of a named key. An array property's own label is still
just its own entry in the parent's `x-ui.properties`; nothing new there either.

A nested `<ul>`/`<dl>` crammed into a list-view table cell looks bad, but that's not a renderer
problem — §3 already lets the collection response schema declare a different, independent
`x-ui.properties` than the item schema, so the fix is "don't list a heavy nested/array property in
the collection schema's `x-ui.properties`," not a code change.

Left open, low priority for v1: no truncation for large arrays — a 500-element array renders as a
500-`<li>` list on the detail page. Acceptable known limitation (no pagination-within-item yet),
not a blocker.

## 10. v2: full CRUD — synthetic form paths

`RequestHandlerProvider#withCrudFormPathsAndActions` synthesizes, per declared path, the same way
§2 synthesizes `/ui` but **collection-dependent** rather than a fixed literal list: `GET
<collection>/new` wherever a `POST` exists, `GET <collection>/{id}/edit` wherever a `PATCH`/`PUT`
exists. Run **before** `EffectiveOpenApiDoc` (unlike `withHtmlUiPaths`, which still runs after it):
these synthetic GETs resolve to the same real, already-declared logical collection as the path
they're derived from (`EffectiveOpenApiDoc.collectionNameFromPath`/`CollectionNameProvider` both
strip a trailing `/new`/`/edit` before their existing `/getCollection`/`{id}` stripping), so letting
`EffectiveOpenApiDoc` see them too is what bakes `x-dcentb.mongodb.collection` onto them —
`EditFormRequestHandler` (§11) reuses the exact same Mongo-read processors `ReadItemRequestHandler`
does, and those read that field directly off the operation's own config.

Each synthetic GET also gets the real write operation's own `requestBody` copied onto it (with
`required` stripped — see §11's note on why), so `EffectiveXUi`'s request-body walk (§10a) completes
its `x-ui.properties` the same as any other, plus a marker, `x-dcentb-form: "post"|"patch"|"put"`,
naming which method the rendered form must actually submit as.

The same pass also bakes in, per logical collection, `x-dcentb.collections.<name>.availableActions:
{"create", "edit", "delete"}` (booleans) — not derivable later from a single operation's own config,
since `setupPathConfigMapper` strips `paths` entirely before building each operation's config, so
"does a PATCH also exist on this collection" is otherwise invisible from, say, the GET-collection
operation's own config. This is what makes Add/Edit/Delete button visibility (§15) possible.

Known, deliberate limitation: an item whose id happens to literally be `new` (on a collection with
a `POST`) or `edit` (as the last path segment) becomes unreachable via the synthetic convenience
path — the literal synthetic path always wins over the `{id}` wildcard in `PathConfigMapper`. Not
checked at startup, unlike `/ui`'s reserved-path collisions: there's no spec-level declaration to
detect, since this only collides with a runtime data value, not something the author wrote.

### 10a. `EffectiveXUi` also walks request-body schemas

Previously 2xx-response-only (by design, per the original §4). Now also walks every operation's
`requestBody.content['application/json'].schema` with the same `SchemaWalker`, same cycle-guarded,
shared-`$ref`-schema-completed-once semantics as the response walk. A schema commonly `$ref`'d by
both a resource's request body and its response (the usual case) gets completed once either way —
this is what gives create/edit forms their field order/labels for free, with zero new annotation
syntax.

## 11. v2: `CreateFormRequestHandler` / `EditFormRequestHandler`

- **`CreateFormRequestHandler`** (`GET <collection>/new`): `AuthenticationProcessor` →
  `FormAccessController` (new — the same coarse, best-effort "does this caller have any permission
  at all on this collection" check as `CollectionVisibility`, used everywhere else a write
  affordance needs gating) → `CreateFormResponseCreator` (new — produces a bare `200`, empty body;
  `UNRESTRICTED_ACCESS`, since this isn't a per-collection API resource with a response schema to
  filter).
- **`EditFormRequestHandler`** (`GET <collection>/{id}/edit`): `AuthenticationProcessor` →
  `FormAccessController` → **the exact same read pipeline `ReadItemRequestHandler` uses**
  (`OASRequestDeserializer` → `UserInfoProvider` → `RequestAccessController` →
  `DatabaseCommandReadCreator` → `DatabaseCommandRunner` → `DatabaseCommandResponseVerifier` →
  `CurrentStateFromDatabaseApplier` → `CurrentStateItemDecorator` → `CurrentStateAccessController`
  → `CurrentStateResponseCreator`) — `FormAccessController` is the only addition, gating the
  coarse *write* permission a plain read wouldn't otherwise apply.
- `requestBody`'s `required` flag is deliberately stripped off the copy §10 attaches to these
  synthetic GETs: `OASRequestDeserializer` delegates to `OAS3Deserializer`, which throws a
  missing-body error for *any* operation whose `requestBody` is `required: true` and has no body,
  with no method-awareness at all — a bare `GET .../edit` would otherwise 400 on exactly the
  requestBody its real `PATCH`/`PUT` declares required. The real write operation's own, untouched
  `requestBody` still enforces `required` on the actual write; this copy only exists for rendering.

## 12. v2: `FormModelBuilder` — the form counterpart of `RenderTreeBuilder`

`rest/processor/html/FormModelBuilder.java`. Recursive, parallel to `RenderTreeBuilder`, but
builds form *input* nodes instead of display `<dt>/<dd>` nodes, from a request-body schema (never
a response schema) plus an optional current/submitted value and an optional errors envelope:

```
scalar: {"kind":"scalar","name","label","widget","required","value"?,"checked"?,"options"?,"error"?}
object: {"kind":"object","label","fields":[...]}
array:  {"kind":"array","label","itemFields":[...],"itemTemplate":<node>}
```

- **Field set**: the request-body schema's own direct `properties`, minus anything marked
  `readOnly: true` **on the property's own declaration site** (not after resolving a `$ref` —
  that's where an author marks a shared field read-only for one particular usage). An object field
  whose children are *all* filtered out this way is dropped entirely, not rendered as an empty
  section.
- **Naming**: bracket-path, built while recursing — `address[street]` (nested object),
  `grades[0][subject]` (an existing array-of-objects row), `grades[__INDEX__][subject]` (the one
  blank template row — §14 clones this client-side), `tags[0]` (array of scalars, no extra
  nesting level).
- **Widget inference**: `boolean` → checkbox, `integer`/`number` → number, `enum` → select (with
  an `"options"` array on the node), `format: "date"/"date-time"` → the matching HTML5 input type
  directly (`date`/`datetime-local` — no translation needed, `form.ftlh`'s generic `<input
  type="${field.widget}">` branch just works), else text; an `x-ui.widget` override on the
  property's own schema takes priority over all of the above.
- **Error mapping**: a JSON Pointer like `/request/body/grades/0/subject` (the unified error-body
  shape every validation/conflict failure already uses — `ApiErrorResponses`/`ApiErrorCreator`)
  becomes the bracket-path `grades[0][subject]` by stripping the `/request/body` prefix and
  joining the remaining segments; anything that doesn't start with that prefix, or whose bracket
  path doesn't match any rendered field (a `readOnly` field that still got rejected, or a
  conflict error on some unrendered property), lands in a **general-errors list** instead of being
  silently dropped — rendered once, above the form.

## 13. v2: write-method outcomes, and generic sibling-link rendering

`HtmlViewModelBuilder.build` grows method-aware:

- **A successful write** (`POST`/`PUT`/`PATCH`/`DELETE`, 2xx) never renders a page at all —
  `viewType: "redirect"`, and `HtmlRenderingProcessor` turns that into a `200` response with an
  `HX-Redirect` header (htmx's own convention for "navigate the whole browser there" — a real 3xx
  here would just have htmx try to swap the redirect target's body in as a fragment, since the
  submit itself is an AJAX call, not a navigation). Destination: the written item's own
  `meta.href` for create/update; the collection path itself (the operation's declared path with
  its trailing `{id}` segment stripped) for delete, which has no body to read an href from.
- **A failed write on an operation with a requestBody** (4xx) re-renders the *same* `"form"`
  viewType instead of the generic error page — `FormModelBuilder.build` again, but now with
  whatever was actually submitted (`request.body`) as the current value and the error response's
  own body as the errors envelope.
- **`GET .../new` / `.../{id}/edit`** (the `x-dcentb-form` marker from §10) also render `"form"` —
  blank, or pre-filled from the just-read current item.
- **Every other top-level property of a collection response** (`next`, `best`,
  `contacts.business`, any `href`-shaped link anywhere) renders generically alongside the table,
  via the same `RenderTreeBuilder.buildNode` call already used everywhere else — this needed no
  new mechanism, just closing a gap: `HtmlViewModelBuilder` used to extract `body.items` for the
  table and silently discard every sibling property. Order/labels come for free from whatever
  `x-ui.properties` the response schema declares, same as everything else. See §6: this fully
  replaces the old pagination heuristic, with no fallback.
- Availability of the Add/Edit/Delete affordances themselves (§15) is computed once,
  `availableActionsFor`: structural existence (§10's `availableActions` flags) **and** the same
  coarse `CollectionVisibility` check the dashboard (§2) already uses — a caller who can't see a
  collection on the dashboard doesn't see Edit/Delete buttons for it either, even though clicking
  one through would just 403 harmlessly either way.

## 14. v2: nested object/array editing ("inlines") — client-side mechanics

No server round-trip for Add/Remove — the array submitted is whatever's physically present in the
form's DOM at submit time, rebuilt in **DOM-encounter order**, not sorted by the numeric literal in
each input's bracket-path name (removing a row and leaving a gap — rows `0` and `2` remaining —
still produces a dense 2-element array in the order the rows actually appear).

`templates/html-ui/form-script.ftlh` — one first-party script, inlined via `<#include>` from
`form.ftlh` (guarded by `<#if !isHtmx>`, so it's only emitted once per real page load, never
re-executed on a failed-submit htmx swap, which would otherwise register duplicate listeners/
extensions on every retry) — does two independent jobs:

1. **`htmx.defineExtension("dcentb-json-enc", ...)`** — htmx's own plugin mechanism for fully
   overriding request serialization (stock `json-enc` only flattens fields with no nesting and no
   type coercion, which stopped being enough the moment nesting entered scope). `encodeParameters`
   walks the `<form>` element's own `elements` directly (not htmx's already-flattened
   `parameters`), parses each bracket-path name, and builds real nested JSON, coercing each leaf
   from its input's own type (`checkbox` → boolean, always present regardless of checked state;
   `number` → number or `null` if blank; else string).
2. **Generic Add/Remove-row handling**, driven by data attributes, not per-field code: "Add" finds
   the `.inline-group` container's `<template>` (the clone source — deliberately a native
   `<template>`, never a hidden row, since a hidden row's inputs would still submit a phantom
   blank row every time), clones it, replaces every `__INDEX__` in the clone's names/ids with
   `data-next-index` (a monotonically increasing per-container counter, never derived from the
   current row count — avoids index collisions after a removal), and appends it. "Remove" is
   wired via **event delegation on `document`**, not a one-time listener — the only way rows added
   *after* page load also get a working Remove button.

`form.ftlh` has its own recursive macro, `renderField` (parallel to `value.ftlh`'s `renderNode`,
but defined *before* its own call site in the same file, unlike `value.ftlh` — a same-file macro
needs to already be registered in FreeMarker's top-to-bottom execution order, unlike an `<#import>`
of a separate file, which is fully processed before any of its macros can be called).

Not in scope: drag-to-reorder rows; deep nested-inlines-within-array-rows is expected to work
structurally (the recursion doesn't special-case depth) but isn't the tested target. No change to
the security surface: the server validates whatever JSON arrives through the normal schema
pipeline regardless of how the browser's JS assembled it — a client could already send any array
shape directly via `curl` today, with or without this feature.

## 15. v2: Add/Edit/Delete affordances on the list/detail views

`collection.ftlh`: a "+ Add" button (`${collectionPath}/new`) when `availableActions.create`; per
row, "Edit" (`${rowHref}/edit`) and a `hx-delete` "Delete" button when `availableActions.edit`/
`.delete`. `item.ftlh`: the same two buttons once, against `selfHref` (the item's own
`meta.href`). Delete uses `hx-confirm` (htmx's native confirm-dialog attribute) plus `hx-target="
#main-content" hx-swap="innerHTML"` — not the default (replacing the button's own content) and
not a whole-`<body>` swap (which would destroy the page shell on a failed delete, since that
response's `isHtmx`-aware fragment never includes `<header>` etc.) — `#main-content` (an id added
to `layout.ftlh`'s `<main>`) is exactly the page's own content area, correct for both outcomes: a
successful delete never actually swaps anything (§13's `HX-Redirect` short-circuits htmx's normal
swap handling entirely), and a failed delete's generic error-page fragment replaces just the table,
leaving the header/CSS/script intact.

## 16. v2: visual theme

`layout.ftlh`'s `<style>` block, in the *style* of Django Admin's classic look (original CSS, not
literally importing Django's own stylesheet, which is tightly coupled to Django's own markup/class
names) — palette expressed as CSS custom properties on `:root` so a later re-theme is a small,
local change: a teal/blue primary for the header bar and primary buttons, muted red for delete
actions and inline/general errors, alternating row stripes on tables, bordered boxed forms with
per-field help/error text, bordered nested-object sections, bordered striped inline array rows
with an "Add another `<label>`" button (deliberately borrowing that exact phrasing — a recognizable
Django-admin convention). Desktop-first; a "good default," not a dedicated responsive pass.

## 17. v2: automated end-to-end tests

`dcentb-todo-demo/src/test/java/com/zuunr/demo/todo/TodoLifecycleE2EIT.java` — Playwright's Java
binding (`com.microsoft.playwright:playwright`), a `*E2EIT.java` (Failsafe-bound like every other
`*IT.java` here, since it needs a live app *and* a real browser — never picked up by a plain
`mvn test`, only `mvn verify`). `@SpringBootTest(webEnvironment = RANDOM_PORT)` boots the real app
in-process against a dedicated Mongo database (`todo-demo-e2e-test`); the test reads alice's
auto-provisioned api-key straight back out of the `api-keys` collection and logs in through the
real `/ui/login` form — no shortcuts around the actual browser-facing pipeline.

One happy-path lifecycle: log in → create a todo with one nested `subtasks` row → see it in the
list → edit it (add a second row, remove the first — proving the "DOM-encounter order, not sorted
by index" rule from §14) → confirm the change → delete it → confirm it's gone. Starts with a clean
slate (drops the `todos` collection) rather than relying solely on its own delete step for
cleanup, so a prior interrupted run never leaves the next one with stale data.

Three real bugs surfaced only by driving an actual browser against the actual templates — exactly
the gap this suite was meant to close, not re-proving business logic the unit tests above already
cover precisely:
- A FreeMarker crash on array-row object nodes (`form.ftlh`'s `renderField` tried to render
  `${field.label}` unconditionally, but an array row's own object node never has one).
- The synthetic edit-form GET missing the real `GET <item>` operation's own
  `x-dcentb.accessControl` (§10/§11's fix).
- A collection response's own undeclared `meta.href` self-link (injected by dcentb regardless of
  what the schema says) never rendering, because the sibling-link code accidentally reused the
  schema-driven `x-ui.properties` enumeration instead of falling back to the body's own keys.

A separate, `storageState`-gated Auth0 suite (§8a) remains a follow-up, not yet built: that saved
browser state is a live credential and must never be committed — add any future
`*-storage-state.json` file to `.gitignore` before introducing it, and have that suite skip
cleanly (not fail the build) when the file isn't present locally. The routinely-run suite above
deliberately only exercises the api-key login path, which needs no such file.

## 18. v2: worked example

`dcentb-todo-demo/src/main/resources/todo-api.openapi.json` now declares `PATCH`/`DELETE` on
`/todos/{id}` (alongside the existing `POST`/`GET`), a `subtasks` array-of-objects field on `Todo`
(exercising §14's inlines), and `readOnly: true` on `Todo.properties.meta` (so the create/edit form
correctly excludes server-controlled fields). `OpenApiSpecSmokeIT` (a `*IT.java`, needing a live
MongoDB, run via `mvn verify`) confirms the spec still boots a `RequestHandlerProvider` end to end.

## Issues and risks with this design

**A schema's `x-ui` is shared everywhere that schema is referenced.** Because `x-ui` lives on the
schema definition, not on the `$ref` call site, if `Meta_item_v1` is reused across multiple
collections, all of them get identical `meta` labels/ordering. Almost certainly what you want (one
source of truth) — but it means "same field, different label per collection" isn't expressible
without duplicating the schema under a different name. Worth knowing in advance rather than
discovering it as a limitation later.

**Locale key format mismatch.** `Accept-Language` arrives hyphenated per RFC (`sv-SE`); the
`displayName` convention here is underscored, Java-`Locale`-style (`sv_SE`). The render-time
lookup needs to normalize one to the other — small, but easy to get backwards once and then have
every non-default locale silently fall back to raw keys.

**Restart-to-pick-up-spec-changes applies here too.** Not new — already true of every other
`x-dcentb` default — but worth restating since `x-ui`/effective-x-ui adds another thing that goes
stale until restart if someone expects to tweak a label and refresh the browser.
