<#-- List view: one table, columns from the item schema's x-ui.properties - see
     html-ui-rendering-design.md section 9. The first cell of a row links to rowHrefs[row]
     (the item's meta.href) when present.
     Full-CRUD-HTML-UI extension: "+Add" (gated on availableActions.create) and, per row,
     Edit/Delete (gated on availableActions.edit/delete) - both derived from whatever write
     methods the collection's own spec actually declares plus the caller's coarse permission,
     never static per-template config (see HtmlViewModelBuilder#availableActionsFor). "extraNode"
     is every other top-level property of the collection response (next/best/contacts/... -
     any "href"-shaped link anywhere, rendered generically) - section 7: no client-side
     pagination heuristic any more, a response with no such link simply shows none. -->
<#import "layout.ftlh" as layout>
<#import "value.ftlh" as value>
<@layout.page title=pageTitle isHtmx=isHtmx>
<div class="page-actions">
<h1>${pageTitle}</h1>
<#if availableActions.create>
<a class="button" href="${collectionPath}/new">+ Add</a>
</#if>
</div>
<#if rows?size == 0>
<p class="empty">(no items)</p>
<#else>
<table>
<thead><tr>
<#list columns as column>
<th>${column.label}</th>
</#list>
<#if availableActions.edit || availableActions.delete>
<th></th>
</#if>
</tr></thead>
<tbody>
<#list rows as row>
<tr>
<#list row as cell>
<td>
<#if cell_index == 0 && rowHrefs[row_index]??>
<a href="${rowHrefs[row_index]}"><@value.renderNode cell/></a>
<#else>
<@value.renderNode cell/>
</#if>
</td>
</#list>
<#if availableActions.edit || availableActions.delete>
<td class="actions">
<#if availableActions.edit && rowHrefs[row_index]??>
<a href="${rowHrefs[row_index]}/edit">Edit</a>
</#if>
<#if availableActions.delete && rowHrefs[row_index]??>
<button class="danger" hx-delete="${rowHrefs[row_index]}" hx-confirm="Delete this item?" hx-target="#main-content" hx-swap="innerHTML">Delete</button>
</#if>
</td>
</#if>
</tr>
</#list>
</tbody>
</table>
</#if>
<#if extraNode??>
<@value.renderNode extraNode/>
</#if>
</@layout.page>
