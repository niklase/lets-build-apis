# Working on a dcentb backend

dcentb turns an OpenAPI document into a running CRUD backend. There is no controller, entity,
or repository layer to write for ordinary CRUD - the spec *is* the implementation. Write Java
only for `ItemDecorator` (derived/embedded data) and `TaskProcessor` (react to writes); see
`dcentb-students-demo` for both.

**Never call `MongoJsonDB`/`MongoJsonDBHandle` directly from an `ItemDecorator`, `CollectionDecorator`,
or `TaskProcessor`.** Always go through `SystemApiClient` instead - see
`docs/no-direct-db-access-from-app-code.md` for why, and for how to reach it from reflectively-
constructed vs. Spring-managed app code.

## Designing a new collection or feature

Before scaffolding paths/schemas for something new, read `docs/backend-design-process.md` - it
walks data model, relations/lifecycle, actors/permissions, minimal write surface, and
decoration/async as a graph you revisit, not a one-pass checklist, and maps each area onto real
`x-dcentb` concepts. The `dcentb-backend-designer` skill
(`.claude/skills/dcentb-backend-designer/`) automates the conversation and keeps a living design
doc per feature. It ships at `skills/dcentb-backend-designer/` (plain directory, not
`.claude/skills/`, so it's tracked and shipped with this module) - copy it into your own
project's `.claude/skills/dcentb-backend-designer/` to activate it there.

## Validate before and after every change

Run the validator - it needs no Spring context and no MongoDB, so it's the fast feedback loop:

```
java -cp <dcentb-jar-with-dependencies> com.zuunr.dcentb.schema.ValidateDcentbSpecCli <path>
```

Point it at the root spec file to check the whole assembled document (official OAS 3.1 shape,
plus dcentb's own `x-dcentb` extension shape), or at one file under `collections/` to check
just that file in isolation - useful when a sibling collection file is currently broken or
mid-edit. A failure names the exact JSON pointer and the specific problem; fix that location,
don't guess.

Never invent an `x-dcentb` key you haven't seen used elsewhere in this project. An unknown key
under `x-dcentb` is rejected by the validator (unknown keys elsewhere in the document are not
currently all caught - see dcentb's own README for that limitation - so don't rely on silence
there as confirmation).

## Splitting a spec across files

A dcentb spec can be one file, or a root file plus any number of files under a sibling
`collections/` directory - whichever that root file's own `dcentb.openapi.file` resource sits
next to. Nothing has to be registered anywhere; any `*.json` file found there is picked up
automatically. If there's no `collections/` directory, nothing about this applies.

**When adding a new collection: create `collections/<name>.json`. Put only that collection's
own paths, its own schemas, and its `x-dcentb.collections.<name>` block there. Never add a new
collection's entries into an existing collection file - even a small one - create a new file
instead.** This isn't technically enforced (the assembler happily merges any number of
collections declared in one file), but it's the convention this project follows, and it's the
entire point of splitting a spec up in the first place - don't recreate one giant file one
directory level down.

Start from `docs/templates/COLLECTION_NAME.json` rather than from scratch - it has all seven
operations (GET/POST collection, POST getCollection, GET/PATCH/PUT/DELETE item) already wired up,
with one open (`{}`) placeholder role whose `requestSchema`/`responseSchema` on every operation
`$ref` into that role's `readItem`/`writeItem`/`readCollection`/`queryItem`/`queryCollection`
catalog entries - the same indirection `students.json` uses, just with nothing restricted yet.
Rename `COLLECTION_NAME`/`ROLE_NAME`/`PROPERTY_NAME`, then tighten permissions and extend the
`allOf`/`additionalProperties` write-whitelist as real fields and roles arrive.

A collection file is a genuine (partial) OpenAPI document - the same key paths as the root
file, not a bespoke shape:

```json
{
  "paths": { "/teachers/{id}": { "...": "..." } },
  "components": {
    "schemas": {
      "Teachers_item_v1": { "type": "object", "properties": { "...": "..." } }
    }
  },
  "x-dcentb": {
    "collections": {
      "teachers": { "dbSchema": { "$ref": "#/components/schemas/Teachers_item_v1" } }
    }
  }
}
```

It does not need `openapi`/`info` to be valid for dcentb's own purposes, but using the real
`components.schemas`/`$ref` convention means the file can still be opened directly in a generic
OpenAPI editor for a quick visual check during development (with those two fields added
temporarily) - that's *why* the shape matches real OpenAPI instead of inventing something
custom.

## Referencing a schema you don't own

Shared types (anything more than one collection uses) live in the root file's
`components.schemas`, never duplicated. If a collection file's own schema needs one via `$ref`
but doesn't own it, stub it so the file stays self-consistent on its own:

```json
"Meta_item_v1": { "x-dcentb-defined-elsewhere": true }
```

The assembler never merges a stubbed entry - the real definition must exist exactly once,
somewhere (root file, or another collection file). Stub as many places as you like; declaring
the *real* schema in more than one place, or stubbing a name that's never actually defined
anywhere, both fail fast at assembly time.

## What's enforced vs. what's convention

The assembler fails fast on: a path, schema name, or collection name declared for real in more
than one place; a schema name stubbed but never really defined anywhere. It does **not**
enforce one collection per file, or that a schema a file uses is stubbed when it should be -
those are the conventions above, not guardrails. Follow them anyway.
