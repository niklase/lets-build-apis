<#-- Create/edit form - shared by "GET .../new", "GET .../{id}/edit", and a failed POST/PUT/
     PATCH's own re-render (see HtmlViewModelBuilder's "form" viewType) - full-CRUD-HTML-UI
     design, sections 3 and 5.

     "#form-page" is the htmx swap target/source: the <form> targets its own enclosing div
     with hx-swap="outerHTML" rather than swapping its own innerHTML, so a failed submit's
     response (this same template, re-rendered with inline errors) can safely replace the
     *whole* div - including the <form> tag itself - without ending up with a <form> nested
     inside itself. -->
<#import "layout.ftlh" as layout>

<#-- Recursive, parallel to value.ftlh's renderNode - walks FormModelBuilder's own node shape
     ({"kind": "object"|"array"|"scalar", ...} - see its own Javadoc), not RenderTreeBuilder's.
     Defined before use: unlike value.ftlh (a separate, <#import>'d namespace, fully processed
     before any of its macros are called), this macro lives in the same file as its own call
     site below, so it must be registered first in FreeMarker's top-to-bottom execution order. -->
<#macro renderField field>
<#if field.kind == "object">
<#-- A named object field (e.g. "address") always has a label; an array row's own object
     node (one row of an array-of-objects field, e.g. one "subtasks" entry) never does - its
     identity is its position in the array, not a field name - so the legend is conditional. -->
<fieldset class="nested-object">
<#if field.label??><legend>${field.label}</legend></#if>
<#list field.fields as child>
<@renderField child/>
</#list>
</fieldset>
<#elseif field.kind == "array">
<fieldset class="inline-group" data-next-index="${field.itemFields?size}">
<legend>${field.label}</legend>
<div class="inline-rows">
<#list field.itemFields as row>
<div class="inline-row">
<@renderField row/>
<button type="button" data-action="remove-row" class="remove-row">Remove</button>
</div>
</#list>
</div>
<template>
<div class="inline-row">
<@renderField field.itemTemplate/>
<button type="button" data-action="remove-row" class="remove-row">Remove</button>
</div>
</template>
<button type="button" data-action="add-row" class="add-row">Add another ${field.label}</button>
</fieldset>
<#else>
<div class="form-field<#if field.error??> has-error</#if>">
<label for="${field.name}">${field.label}<#if field.required> *</#if></label>
<#if field.widget == "checkbox">
<input type="checkbox" id="${field.name}" name="${field.name}"<#if field.checked??><#if field.checked> checked</#if></#if>>
<#elseif field.widget == "select">
<select id="${field.name}" name="${field.name}"<#if field.required> required</#if>>
<option value=""></option>
<#list field.options as option>
<option value="${option}"<#if field.value?? && field.value == option> selected</#if>>${option}</option>
</#list>
</select>
<#else>
<input type="${field.widget}" id="${field.name}" name="${field.name}" value="${field.value!''}"<#if field.required> required</#if>>
</#if>
<#if field.error??>
<p class="field-error">${field.error}</p>
</#if>
</div>
</#if>
</#macro>

<@layout.page title=pageTitle isHtmx=isHtmx>
<div id="form-page">
<h1>${pageTitle}</h1>
<#if generalErrors?size gt 0>
<div class="errornote">
<ul>
<#list generalErrors as message>
<li>${message}</li>
</#list>
</ul>
</div>
</#if>
<form hx-ext="dcentb-json-enc" hx-${formMethod}="${formAction}" hx-target="#form-page" hx-swap="outerHTML">
<#list fields as field>
<@renderField field/>
</#list>
<button type="submit">Save</button>
</form>
</div>
<#if !isHtmx>
<#include "form-script.ftlh">
</#if>
</@layout.page>
