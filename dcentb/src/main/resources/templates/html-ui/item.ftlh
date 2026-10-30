<#-- Detail view - also serves the "/ui" dashboard (its root is just an object with a
     "collections" array property, rendered generically, per design doc section 9). -->
<#import "layout.ftlh" as layout>
<#import "value.ftlh" as value>
<@layout.page title=pageTitle isHtmx=isHtmx>
<@value.renderNode root/>
</@layout.page>
