<#-- The one hand-written, non-schema-driven page in the whole HTML UI - see
     html-ui-rendering-design.md section 8. Always a full page (never an htmx fragment): a
     login form is never submitted via htmx. -->
<#import "layout.ftlh" as layout>
<@layout.page title="Log in" isHtmx=false showLogout=false>
<h1>Log in</h1>
<#if errorMessage??>
<p class="error">${errorMessage}</p>
</#if>
<#list oidcBrowserLoginSchemes![] as scheme>
<p><a href="/ui/login/${scheme}?next=${next}"><button type="button">Log in with ${scheme}</button></a></p>
</#list>
<#if (oidcBrowserLoginSchemes![])?has_content><hr></#if>
<form method="post" action="/ui/login">
<input type="hidden" name="next" value="${next}">
<label>API key<br><input type="password" name="apiKey" autofocus required></label>
<p><button type="submit">Log in</button></p>
</form>
</@layout.page>
