<#-- The one hand-written, non-schema-driven page in the whole HTML UI - see
     html-ui-rendering-design.md section 8. Always a full page (never an htmx fragment): a
     login form is never submitted via htmx. -->
<#import "layout.ftlh" as layout>
<@layout.page title="Log in" isHtmx=false showLogout=false>
<h1>Log in</h1>
<#if errorMessage??>
<p class="error">${errorMessage}</p>
</#if>
<p><a href="/ui/login/auth0?next=${next}"><button type="button">Log in with Auth0</button></a></p>
<hr>
<form method="post" action="/ui/login">
<input type="hidden" name="next" value="${next}">
<label>API key<br><input type="password" name="apiKey" autofocus required></label>
<p><button type="submit">Log in</button></p>
</form>
</@layout.page>
