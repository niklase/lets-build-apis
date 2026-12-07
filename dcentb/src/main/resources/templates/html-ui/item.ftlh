<#-- Detail view - also serves the "/ui" dashboard (its root is just an object with a
     "collections" array property, rendered generically, per design doc section 9).
     Full-CRUD-HTML-UI extension: Edit/Delete buttons (gated on availableActions.edit/delete -
     both false for the dashboard, which has no real collection behind it, so these render as
     a no-op there). -->
<#import "layout.ftlh" as layout>
<#import "value.ftlh" as value>
<@layout.page title=pageTitle isHtmx=isHtmx>
<div class="page-actions">
<h1>${pageTitle}</h1>
<div>
<#if availableActions.edit && selfHref??>
<a class="button" href="${selfHref}/edit">Edit</a>
</#if>
<#if availableActions.delete && selfHref??>
<button class="danger" hx-delete="${selfHref}" hx-confirm="Delete this item?" hx-target="#main-content" hx-swap="innerHTML">Delete</button>
</#if>
</div>
</div>
<@value.renderNode root/>
</@layout.page>
