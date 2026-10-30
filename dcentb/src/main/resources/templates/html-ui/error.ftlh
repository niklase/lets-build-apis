<#-- 403/404/generic error fragment. -->
<#import "layout.ftlh" as layout>
<#import "value.ftlh" as value>
<@layout.page title=pageTitle isHtmx=isHtmx>
<h1>${errorTitle}</h1>
<@value.renderNode errorNode/>
</@layout.page>
