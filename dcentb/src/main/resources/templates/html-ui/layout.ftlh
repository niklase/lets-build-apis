<#-- The full-page shell wrapped around a fragment on a non-htmx (first/full) navigation -
     see html-ui-rendering-design.md section 7. Skipped entirely when isHtmx is true, so a
     htmx-triggered request gets just the nested fragment for in-place swapping.
     Visual theme (full-CRUD-HTML-UI design, section 9): a Django-Admin-*inspired* palette and
     layout - original CSS, not Django's own stylesheet, since that's tightly coupled to
     Django's own markup/class names. Palette expressed as CSS custom properties so a later
     re-theme is a small, local change. Desktop-first - a "good default," not a dedicated
     responsive pass. -->
<#macro page title isHtmx showLogout=true>
<#if isHtmx>
<#nested>
<#else>
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${title}</title>
<script src="https://unpkg.com/htmx.org@2.0.3"></script>
<style>
:root {
  --primary: #417690;
  --primary-dark: #2b5266;
  --accent: #79aec8;
  --accent-light: #e8f1f5;
  --danger: #ba2121;
  --danger-light: #fbeaea;
  --row-stripe: #f8f8f8;
  --row-hover: #f1f7fa;
  --border: #ddd;
  --text: #1a1a1a;
  --muted: #666;
}
* { box-sizing: border-box; }
body { font-family: system-ui, -apple-system, sans-serif; max-width: 960px; margin: 0 auto; padding: 0 1rem 2rem; color: var(--text); background: #fff; }
header { background: var(--primary); margin: 0 -1rem 1.5rem; padding: 0.8rem 1rem; display: flex; justify-content: space-between; align-items: center; }
header a, header button.linklike { color: #fff; text-decoration: none; font-weight: 600; background: none; border: none; cursor: pointer; font-size: 1rem; padding: 0; }
header a:hover, header button.linklike:hover { text-decoration: underline; }
h1 { color: var(--primary-dark); }
table { border-collapse: collapse; width: 100%; margin-top: 0.5rem; }
th, td { border: 1px solid var(--border); padding: 0.5rem 0.7rem; text-align: left; vertical-align: top; }
th { background: var(--primary); color: #fff; font-weight: 600; }
tbody tr:nth-child(even) { background: var(--row-stripe); }
tbody tr:hover { background: var(--row-hover); }
td.actions { white-space: nowrap; text-align: right; }
dl { margin: 0; }
dt { font-weight: 600; margin-top: 0.6rem; color: var(--muted); }
dd { margin: 0; }
dd dl { margin-left: 1rem; }
.empty { color: #888; }
.page-actions { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 0.5rem; }
a.button, button.button, button[type="submit"] {
  display: inline-block; background: var(--primary); color: #fff; border: none; border-radius: 3px;
  padding: 0.45rem 0.9rem; font-size: 0.95rem; text-decoration: none; cursor: pointer;
}
a.button:hover, button.button:hover, button[type="submit"]:hover { background: var(--primary-dark); }
button.danger { background: var(--danger); }
button.danger:hover { background: #8f1a1a; }
.errornote { background: var(--danger-light); border: 1px solid var(--danger); color: var(--danger); border-radius: 3px; padding: 0.6rem 0.9rem; margin-bottom: 1rem; }
.errornote ul { margin: 0; padding-left: 1.2rem; }
form .form-field { margin-bottom: 1rem; }
form .form-field.has-error input, form .form-field.has-error select { border-color: var(--danger); }
form label { display: block; font-weight: 600; margin-bottom: 0.25rem; }
form input[type="text"], form input[type="number"], form input[type="date"], form input[type="datetime-local"], form select {
  width: 100%; max-width: 420px; padding: 0.4rem 0.5rem; border: 1px solid var(--border); border-radius: 3px; font-size: 0.95rem;
}
form .field-error { color: var(--danger); font-size: 0.85rem; margin: 0.25rem 0 0; }
fieldset.nested-object { border: 1px solid var(--border); border-radius: 4px; padding: 0.8rem 1rem; margin: 0 0 1rem; background: var(--accent-light); }
fieldset.nested-object legend, fieldset.inline-group legend { font-weight: 600; color: var(--primary-dark); padding: 0 0.3rem; }
fieldset.inline-group { border: 1px solid var(--border); border-radius: 4px; padding: 0.8rem 1rem; margin: 0 0 1rem; }
.inline-row { border: 1px solid var(--border); border-radius: 4px; padding: 0.7rem 0.8rem; margin-bottom: 0.6rem; position: relative; }
.inline-rows .inline-row:nth-child(even) { background: var(--row-stripe); }
.inline-row button.remove-row { position: absolute; top: 0.5rem; right: 0.5rem; background: var(--danger); color: #fff; border: none; border-radius: 3px; padding: 0.2rem 0.5rem; font-size: 0.8rem; cursor: pointer; }
.inline-row button.remove-row:hover { background: #8f1a1a; }
button.add-row { background: var(--accent); color: #fff; border: none; border-radius: 3px; padding: 0.35rem 0.7rem; cursor: pointer; }
button.add-row:hover { background: var(--primary); }
</style>
</head>
<body hx-headers='{"Accept":"text/html"}'>
<header>
<a href="/ui">Collections</a>
<#if showLogout>
<form method="post" action="/ui/logout" style="margin:0"><button type="submit" class="linklike">Log out</button></form>
</#if>
</header>
<main id="main-content">
<#nested>
</main>
</body>
</html>
</#if>
</#macro>
