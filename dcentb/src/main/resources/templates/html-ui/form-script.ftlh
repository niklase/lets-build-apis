<#-- The one first-party JS file this feature needs (full-CRUD-HTML-UI design, section 4) -
     inlined (no static-asset-serving mechanism exists in dcentb) and included exactly once
     per real page load by form.ftlh (guarded with "<#if !isHtmx>" there) - never re-included
     on a failed-submit htmx swap, which would otherwise re-register everything below and
     double-fire on every click/submit afterward.

     Two independent jobs:
     1) An htmx extension ("dcentb-json-enc") that replaces htmx's own flat, string-only
        parameter serialization with real nested JSON, built straight from the <form>'s own
        DOM (bracket-path names like "grades[0][subject]" or "address[street]"), with each
        leaf coerced from its input's own type (checkbox -> boolean, number -> number,
        everything else -> string). Arrays are rebuilt in DOM-encounter order, not sorted by
        the numeric literal in the name - removing a row and leaving a gap (rows "0" and "2"
        remaining) still produces a dense 2-element array in the order the rows actually
        appear, never a sparse array or an error.
     2) Generic Add/Remove-row handling for any ".inline-group" (a nested array field) on the
        page, driven entirely by data attributes - no per-field/per-collection code. "Remove"
        is wired via event delegation on "document" so it also covers rows added after page
        load. The clone source is a native <template> (never a hidden row - hidden inputs
        still submit); its "__INDEX__" placeholders are replaced with a per-container counter
        that only ever increases, so a removed row's index is never reused. -->
<script>
(function () {
    function parseBracketPath(name) {
        var segments = [];
        var re = /([^\[\]]+)|\[([^\[\]]*)\]/g;
        var match;
        while ((match = re.exec(name)) !== null) {
            segments.push(match[1] !== undefined ? match[1] : match[2]);
        }
        return segments;
    }

    function finalizeNode(node) {
        if (!(node instanceof Map)) {
            return node;
        }
        var keys = Array.from(node.keys());
        var isArray = keys.length > 0 && keys.every(function (key) { return /^\d+$/.test(key); });
        if (isArray) {
            return keys.map(function (key) { return finalizeNode(node.get(key)); });
        }
        var result = {};
        keys.forEach(function (key) { result[key] = finalizeNode(node.get(key)); });
        return result;
    }

    function leafValue(element) {
        if (element.type === "checkbox") {
            return element.checked;
        }
        if (element.type === "number") {
            return element.value === "" ? null : Number(element.value);
        }
        return element.value;
    }

    function buildNestedJson(form) {
        var root = new Map();
        for (var i = 0; i < form.elements.length; i++) {
            var element = form.elements[i];
            if (!element.name || element.disabled || element.tagName === "BUTTON") {
                continue;
            }
            var segments = parseBracketPath(element.name);
            var node = root;
            for (var depth = 0; depth < segments.length - 1; depth++) {
                var key = segments[depth];
                if (!node.has(key)) {
                    node.set(key, new Map());
                }
                node = node.get(key);
            }
            node.set(segments[segments.length - 1], leafValue(element));
        }
        return finalizeNode(root);
    }

    if (window.htmx) {
        htmx.defineExtension("dcentb-json-enc", {
            onEvent: function (name, evt) {
                if (name === "htmx:configRequest") {
                    evt.detail.headers["Content-Type"] = "application/json";
                }
            },
            encodeParameters: function (xhr, parameters, elt) {
                xhr.overrideMimeType("text/json");
                return JSON.stringify(buildNestedJson(elt));
            }
        });
    }

    document.addEventListener("click", function (evt) {
        var addButton = evt.target.closest('[data-action="add-row"]');
        if (addButton) {
            var container = addButton.closest(".inline-group");
            var template = container.querySelector("template");
            var rows = container.querySelector(".inline-rows");
            var nextIndex = parseInt(container.dataset.nextIndex, 10);
            var fragment = template.content.cloneNode(true);
            fragment.querySelectorAll("[name]").forEach(function (field) {
                field.name = field.name.replace(/__INDEX__/g, nextIndex);
            });
            fragment.querySelectorAll("[id]").forEach(function (field) {
                field.id = field.id.replace(/__INDEX__/g, nextIndex);
            });
            rows.appendChild(fragment);
            container.dataset.nextIndex = String(nextIndex + 1);
            return;
        }
        var removeButton = evt.target.closest('[data-action="remove-row"]');
        if (removeButton) {
            removeButton.closest(".inline-row").remove();
        }
    });
})();
</script>
