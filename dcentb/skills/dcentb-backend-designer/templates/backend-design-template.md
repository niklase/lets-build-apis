# Backend Design: <feature or collection cluster name>

Status per area: `draft` (not started/rough) · `in-progress` · `stable` (ready to generate from)

Work one collection at a time through all five areas before starting the next. See
`dcentb/docs/backend-design-process.md` for the ripple-check table this template is built from.

---

## Collection: <name, plural>

### 1. Data Model — `draft`
Key attributes (name: type — notes):
-

### 2. Relations & Lifecycle — `draft`
Relations to other collections:
-
States / lifecycle (`stateTransitionSchema` candidates):
-

### 3. Actors & Permissions — `draft`
Permission tags that touch this collection:
-
Per tag, what they read (field-level restriction, `readItem`/`readCollection`):
-
Per tag, what they can query/filter by (`queryItem`/`queryCollection`, e.g. forced to their own id):
-

### 4. Write Surface (minimal) — `draft`
What a client must supply (nothing the backend can derive):
-
Per tag, write access (`writeItem` shape):
-

### 5. Decoration & Async — `draft`
`ItemDecorator` / `CollectionDecorator` (sync, same request):
-
`TaskProcessor` (async, via `topics`/`subscribers`, reacts after the write):
-

---

## Decisions
<!-- Why, not what. e.g. "classSummary is decorated, not stored, because teachers edit students
independently and a stored summary would drift." -->
-

## Open / Needs Revisit
<!-- Append here whenever a ripple-check surfaces something stale in another area or collection.
Clear an item only once the area it points at has actually been revisited. -->
-

<!-- Copy the "## Collection: <name>" block above for each additional collection in this feature. -->
