package com.zuunr.dcentb.rest.html;

import com.zuunr.dcentb.spring.DcentbApplicationContextHolder;
import com.zuunr.json.JsonObject;
import freemarker.template.Configuration;
import freemarker.template.Template;
import org.springframework.context.ApplicationContext;

import java.io.StringWriter;

/**
 * Renders a model built by HtmlViewModelBuilder through one of the templates/html-ui/*.ftlh
 * files - see html-ui-rendering-design.md section 9's rendering rewrite. Templates are named
 * ".ftlh", not ".ftl": combined with "recognize_standard_file_extensions" (Spring Boot's own
 * FreeMarker default), that alone gives every template HTML auto-escaping with no explicit
 * output-format configuration here - see freemarker.template.Configuration's own docs for
 * "ftlh"/"ftlx". Every ${...} interpolation in these templates is auto-escaped as a result;
 * there is no HtmlEscaper equivalent to remember to call by hand anymore.
 * <p>
 * Wraps a plain {@link Configuration} rather than reaching for Spring itself, so a test can
 * construct one directly (no Spring context needed) - {@link #fromApplicationContext()} is
 * the one production call site, resolving the Spring-managed bean via
 * {@link DcentbApplicationContextHolder}, the same mechanism ItemDecoratorProcessor already
 * uses to reach a Spring bean from a reflectively-constructed class.
 */
public final class FreemarkerRenderer {

    private static final String TEMPLATE_BASE = "html-ui/";

    private final Configuration configuration;

    public FreemarkerRenderer(Configuration configuration) {
        this.configuration = configuration;
    }

    public static FreemarkerRenderer fromApplicationContext() {
        ApplicationContext applicationContext = DcentbApplicationContextHolder.get();
        if (applicationContext == null) {
            throw new IllegalStateException("No Spring ApplicationContext available yet - "
                    + "the HTML UI needs one to resolve its FreeMarker Configuration bean.");
        }
        return new FreemarkerRenderer(applicationContext.getBean(Configuration.class));
    }

    public String render(String templateName, JsonObject model) {
        try {
            Template template = configuration.getTemplate(TEMPLATE_BASE + templateName);
            StringWriter writer = new StringWriter();
            template.process(model.asMapsAndLists(), writer);
            return writer.toString();
        } catch (Exception e) {
            throw new RuntimeException("Failed to render template \"" + templateName + "\"", e);
        }
    }
}
