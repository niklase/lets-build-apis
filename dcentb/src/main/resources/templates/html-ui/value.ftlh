<#-- The one recursive macro that walks a RenderTreeBuilder node - see
     html-ui-rendering-design.md section 9. Every node is {"type": "object"|"array"|"scalar",
     "value", "children", "isHref"} - uniform regardless of which resource it came from, so
     this macro never needs resource-specific logic. Auto-escaping (this file's ".ftlh"
     extension, see FreemarkerRenderer) covers every ${...} below; no manual escaping. -->
<#macro renderNode node>
<#if node.type == "object">
<dl>
<#list node.children as child>
<dt>${child.label}</dt>
<dd><@renderNode child/></dd>
</#list>
</dl>
<#elseif node.type == "array">
<#if node.children?size == 0>
<span class="empty">(none)</span>
<#else>
<ul>
<#list node.children as child>
<li><@renderNode child/></li>
</#list>
</ul>
</#if>
<#else>
<#if !node.value??>
<span class="empty">&mdash;</span>
<#elseif node.isHref>
<a href="${node.value}">${node.value}</a>
<#else>
${node.value}
</#if>
</#if>
</#macro>
