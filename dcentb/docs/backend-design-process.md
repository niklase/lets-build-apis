# Designing a dcentb backend: an iterative process

This is the thinking that should happen *before* writing any OpenAPI paths/schemas, and that
keeps happening as the spec grows. It's written for a human and an agent equally - if you are an
agent about to scaffold collections for a new feature, read this first.

Because **the spec is the implementation** (see `AGENTS.md`), "designing the backend" and
"designing the OpenAPI document" are the same activity. The five areas below map directly onto
real `x-dcentb` concepts, not abstract design-doc boilerplate.

## The five areas

1. **Data model** - the collections (plural names) and their key attributes. Maps to
   `x-dcentb.collections.<name>.dbSchema` and the schema it points at.
2. **Relations & lifecycle** - how collections reference each other (`$ref`/foreign-key-style
   attributes), and what states an item moves through. Maps to relation attributes plus
   `x-dcentb.collections.<name>.stateTransitionSchema`.
3. **Actors & permissions** - the permission tags (e.g. `admin`, `teacher`, `student`), what each
   needs to read, and what each is allowed to query or filter by. Maps to
   `x-dcentb.collections.<name>.permissions.<tag>.{readCollection, readItem}` for response
   shape, `.{queryCollection, queryItem}` for restricting request query/path parameters (e.g. a
   teacher's `filter.teacherId.eq` forced to their own id - see `students.json`), and to how
   users get those tags (`apiKeyGeneration`/`jwtGeneration`/`oidcUserGeneration`).
4. **Write surface (minimal)** - exactly what a client must supply, and nothing the backend could
   derive instead. Maps to `permissions.<tag>.writeItem`. Keep this small on purpose - see
   "Minimal write surface" below.
5. **Decoration & async** - how a minimal write becomes the full shape readers need. Sync,
   same-request enrichment is an `ItemDecorator`/`CollectionDecorator`. Anything that reacts to a
   write after the fact is a `TaskProcessor` wired through `topics`/`subscribers` (see
   `docs/async-tasks-processing.md`). Both reach data exclusively via `SystemApiClient` - see
   `docs/no-direct-db-access-from-app-code.md`.

## This is a graph, not a pipeline

Working area 3 often forces a change back in area 1 (an attribute needed only so a permission
schema can check it). Working area 4 forces a check of area 3 (who's even allowed to write this)
and area 5 (what fills the gap between the minimal write and the full read shape). Don't treat
1→5 as a checklist you complete once per feature; expect to revisit.

Whenever you change an area, recheck the areas downstream of it before moving on:

| You just changed...        | Recheck...                                                         |
|-----------------------------|----------------------------------------------------------------------|
| 1. Data model               | 3 (do permissions need the new attribute?), 4 (writable or derived?), 5 (does it need decorating?) |
| 2. Relations & lifecycle     | 1 (does the relation need a stored attribute?), 3 (does a state change the permission?), 5 (does a transition need a `TaskProcessor`?) |
| 3. Actors & permissions      | 1 (new attribute needed for a permission check?), 4 (write access per tag) |
| 4. Write surface             | 3 (who's allowed), 5 (what derives the rest) |
| 5. Decoration & async        | 1/2 (did this surface a missing relation or state you hadn't modeled?) |

## Minimal write surface

Area 4 should only ever contain what a client *must* supply - an id-like reference, a user-chosen
value, anything genuinely external. Everything the backend has enough information to compute
belongs in area 5 (`ItemDecorator`/`CollectionDecorator` for sync, `TaskProcessor` for async),
never in the write schema. A write schema that's growing to match the read schema is a sign area 5
was skipped, not a sign the write surface is correct.

## Work one collection at a time, end to end

Take one collection through all five areas - including its permissions and its decorators/task
processors - before starting the next collection. Mark it done, *then* move on. This gives you a
working, reviewable slice sooner than finishing "all collections' data models" before anyone
looks at permissions.

## Working doc

Design decisions for a feature or collection cluster belong in a living markdown file next to the
app module being built (e.g. `dcentb-students-demo/design/<feature>.md`), not in this repo. Use
the template and the guided workflow in the `dcentb-backend-designer` skill, shipped at
`skills/dcentb-backend-designer/` in this module - copy that folder into your own project's
`.claude/skills/dcentb-backend-designer/` to activate it there (Claude Code only loads skills
from under `.claude/skills/`, so the plain `skills/` path here is just where it ships from).

Once a collection is marked `stable`, generate its actual spec file starting from
`docs/templates/COLLECTION_NAME.json`, not from a blank file - it already wires every operation's
`requestSchema`/`responseSchema` to that collection's `readItem`/`writeItem`/`readCollection`/
`queryItem`/`queryCollection` catalog entries, fully open by default; tighten those entries per
tag instead of re-deriving the `$ref` plumbing from scratch.
