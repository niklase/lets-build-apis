---
name: dcentb-backend-designer
description: Guided, iterative design of a dcentb backend - data model, relations/lifecycle, actors/permissions, minimal write surface, and decoration/async - before and while writing the OpenAPI spec. Use when starting a new dcentb collection or feature, or revisiting/extending an existing one. Maintains a living design doc rather than a one-pass form.
---

# dcentb backend designer

Read `dcentb/docs/backend-design-process.md` first if it's reachable from this project (it's
shipped with the dcentb module). If it isn't reachable (this skill was copied into a project that
doesn't vendor dcentb's docs), the five areas and the ripple-check table are summarized below -
use that instead.

This is **not** a linear 1→5 wizard. Treat the five areas as a dependency graph you revisit, not
steps you finish once. Your job each time this skill runs is to figure out what's being touched
today, work it conversationally, and explicitly re-check whatever depends on it - never silently
move on leaving a downstream area stale.

## 1. Find or start the design doc

Look for an existing `design/*.md` file in the app module the user is building (e.g.
`<app-module>/design/<feature>.md`). If none exists, ask where this feature lives and create one
from `templates/backend-design-template.md` in this skill folder.

If the file exists, read it in full before doing anything else - don't re-ask the user things
already answered in it.

## 2. Ask what's in focus

Don't assume "we're starting from area 1." Ask (or infer from what the user just said) which
collection, and which area of that collection, is the actual topic right now. It's equally valid
to land on area 3 first (e.g. "who's allowed to see this") as on area 1.

## 3. Work that area conversationally

- Area 1 (data model) and area 2 (relations/lifecycle): freeform discussion. Push for plural
  collection names and concrete attribute names/types, not placeholders.
- Area 3 (actors/permissions) and area 4 (write surface): good candidates for
  `AskUserQuestion` once the options are concrete (e.g. "which permission tags can write
  `status`?") - these tend to be closed choices once area 1/2 are drafted.
- Area 5 (decoration/async): ask directly whether an enrichment is same-request
  (`ItemDecorator`/`CollectionDecorator`) or must react after the write completes
  (`TaskProcessor` via `topics`/`subscribers`). If unsure, default to `ItemDecorator` unless the
  user describes something that must happen *after* the write is committed or that spans
  collections asynchronously.

While in areas 4 and 5, actively challenge any write field that duplicates something the backend
could derive - the minimal-write-surface principle is the whole point of area 4. And never let a
decorator/processor design reach for `MongoJsonDB`/`MongoJsonDBHandle` directly - it must go
through `SystemApiClient`, lazily, inside `process()` (see
`docs/no-direct-db-access-from-app-code.md`). Flag it immediately if the conversation heads that
way.

## 4. Update the doc, then ripple-check

After editing one area's section, don't just move to whatever's next - check the areas this one
feeds, using this table:

| Changed        | Recheck                                                              |
|----------------|------------------------------------------------------------------------|
| 1. Data model  | 3 (new attr needed for a permission check?), 4 (writable or derived?), 5 (needs decorating?) |
| 2. Relations/lifecycle | 1 (relation needs a stored attribute?), 3 (does a state change permission?), 5 (does a transition need a `TaskProcessor`?) |
| 3. Actors/permissions | 1 (new attribute needed?), 4 (write access per tag) |
| 4. Write surface | 3 (who's allowed), 5 (what derives the rest) |
| 5. Decoration/async | 1/2 (did this surface a missing relation or state?) |

For each recheck: either confirm the other section is still accurate, or append a line to that
collection's `## Open / Needs Revisit` list - don't silently leave it stale, and don't block on
resolving it immediately either. Revisiting later is the normal path, not a failure.

## 5. Mark a collection `stable` and hand off

A collection's block is `stable` only when all five of its areas are filled in and nothing about
it is in `## Open / Needs Revisit`. Once stable, that collection - not the whole feature - is
ready for generation: the actual `collections/<name>.json` file, its schemas, and any
`ItemDecorator`/`TaskProcessor` classes. Start that file from `docs/templates/COLLECTION_NAME.json`
(all seven operations already `$ref`-wired to a placeholder role's `readItem`/`writeItem`/
`readCollection`/`queryItem`/`queryCollection` catalog entries, fully open by default) rather than
from a blank file. Generating from a stable collection is mechanical enough to hand to a
subagent/fresh context if one is available, passing it only that collection's section of the
design doc plus the conventions in `AGENTS.md` - it doesn't need the rest of the design
conversation.

## Summary of the five areas (fallback if the process doc isn't reachable)

1. **Data model** - collections (plural) and key attributes → `dbSchema`.
2. **Relations & lifecycle** - references between collections, item states →
   `stateTransitionSchema`.
3. **Actors & permissions** - permission tags, what each reads, and what each can query/filter by →
   `permissions.<tag>.{readCollection,readItem}` for response shape, `.{queryCollection,queryItem}`
   for restricting request query/path parameters.
4. **Write surface (minimal)** - only what can't be derived → `permissions.<tag>.writeItem`.
5. **Decoration & async** - how the minimal write becomes the full read shape →
   `ItemDecorator`/`CollectionDecorator` (sync) or `TaskProcessor` via `topics`/`subscribers`
   (async, reacts after the write).
