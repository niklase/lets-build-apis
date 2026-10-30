<#-- List view: one table, columns from the item schema's x-ui.properties - see
     html-ui-rendering-design.md section 9. The first cell of a row links to rowHrefs[row]
     (the item's meta.href) when present. -->
<#import "layout.ftlh" as layout>
<#import "value.ftlh" as value>
<@layout.page title=pageTitle isHtmx=isHtmx>
<#if rows?size == 0>
<p class="empty">(no items)</p>
<#else>
<table>
<thead><tr>
<#list columns as column>
<th>${column.label}</th>
</#list>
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
</tr>
</#list>
</tbody>
</table>
<nav class="pagination">
<#if pagination.prevHref??><a href="${pagination.prevHref}">Prev</a></#if>
<#if pagination.nextHref??><a href="${pagination.nextHref}">Next</a></#if>
</nav>
</#if>
</@layout.page>
