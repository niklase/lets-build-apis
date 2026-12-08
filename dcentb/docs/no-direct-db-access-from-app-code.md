# Anti-pattern: app code calling MongoJsonDB directly

**Rule: an app-provided `ItemDecorator`, `CollectionDecorator`, or `TaskProcessor` must never
obtain or call `com.zuunr.mongodb.MongoJsonDB` directly - not via `MongoJsonDBHandle`, not via
`config.as(MongoJsonDB.class)`, not via any other route to the database. The only way app code
reads or writes data is through `SystemApiClient` (`com.zuunr.dcentb.rest.controller.
SystemApiClient`).**

This document exists so an agent (or a human) extending a dcentb backend never reintroduces this
pattern. If you are about to write `MongoJsonDBHandle`/`MongoJsonDB` inside a class under your
app's `decoratorBasePackage`/`taskProcessorBasePackage`, stop and use `SystemApiClient` instead.

## Why this matters

`MongoJsonDB.runCommand(...)` talks to the database directly, below the REST pipeline. It skips
everything that pipeline is responsible for:

- **Authentication/access control** - whatever role restrictions the collection's
  `x-dcentb.collections.<name>` config declares.
- **Other decorators** - a sibling `ItemDecorator`/`CollectionDecorator` on the collection you just
  read never runs, so you can silently get undecorated data.
- **Write-side validation** - `stateTransitionSchema`, required fields, anything else the OpenAPI
  document declares for that collection's writes.
- **Async triggers** - a direct write never produces the change-stream event a real API write
  would, so `TaskProcessor`s subscribed to that collection never fire for it. See
  `docs/async-tasks-processing.md`.

`SystemApiClient` exists specifically so app code never has to make this trade-off. It re-enters
the exact same pipeline a real inbound HTTP request would (deserialization, item decoration,
db, ...) - **nothing is bypassed** - authorized as the built-in SUPERUSER identity (anything any
role could do via the API, on any collection, nothing more; see `SystemApiClient`'s own Javadoc
for the full by-reference security argument for why this can never be triggered by an external
request).

## How to reach SystemApiClient from app code

- **Spring-managed app code** (e.g. a `@Component` `TaskProcessor`) gets it via normal constructor
  injection. See `ClassSummarySyncTaskProcessor` in `dcentb-students-demo`.
- **Reflectively-constructed app code** (e.g. an `ItemDecorator`/`CollectionDecorator`, which is
  resolved by naming convention via a `(JsonValue)` constructor, not as a Spring bean) gets it via
  `DcentbApplicationContextHolder.get().getBean(SystemApiClient.class)` - called **lazily, inside
  `process()`, never in the constructor**. See `ItemDecorator` in `dcentb-students-demo`.

The "never in the constructor" part is load-bearing, not a style preference: an `ItemDecorator` is
resolved (`ItemDecoratorProcessor.resolveDelegate`) while `RequestHandlerProvider` is still being
constructed. `SystemApiClient` is a Spring bean that depends, via `Controller`, on that same
`RequestHandlerProvider`. Resolving `SystemApiClient` eagerly in an `ItemDecorator`'s constructor
would be a circular dependency the first time a real Spring context tries to build it - a startup
failure, not a subtle bug. Resolving it lazily inside `process()` is always safe, because by the
time any request actually runs, the whole app has already finished starting.

## Scope: this is about app code, not dcentb's own internals

dcentb's own framework-internal processors - `ApiKeyAuthenticator`, `JwtAuthenticator`,
`SharedSecretJwtAuthenticator`, their provisioners, `MongoReadinessHealthIndicator`, leader
election, the change-stream listener itself - legitimately use `MongoJsonDB` directly. They sit
below or before the authenticated REST layer by necessity: an authenticator can't authenticate a
request by first routing through the API it's the gatekeeper for. That's a different concern from
this document, which is about code an app author writes - `ItemDecorator`, `CollectionDecorator`,
`TaskProcessor` - under their own `decoratorBasePackage`/`taskProcessorBasePackage`. Don't use
"dcentb's internals do it too" as a justification for app code to do the same.

## How to catch this in review

```
grep -rn "MongoJsonDB\|MongoJsonDBHandle" <app-source-root>
```

run against an app's own `decoratorBasePackage`/`taskProcessorBasePackage` tree should return
nothing. Any hit there - as opposed to inside dcentb's own `com.zuunr.dcentb` internals - is this
anti-pattern and should be rewritten to go through `SystemApiClient`.
