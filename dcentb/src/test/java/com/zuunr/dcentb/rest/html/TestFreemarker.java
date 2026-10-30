package com.zuunr.dcentb.rest.html;

import freemarker.template.Configuration;

/** A real freemarker.template.Configuration, built directly (no Spring context needed) for tests. */
public final class TestFreemarker {

    private static final Configuration CONFIGURATION = build();

    private TestFreemarker() {
    }

    public static FreemarkerRenderer renderer() {
        return new FreemarkerRenderer(CONFIGURATION);
    }

    private static Configuration build() {
        Configuration configuration = new Configuration(Configuration.VERSION_2_3_34);
        configuration.setClassLoaderForTemplateLoading(TestFreemarker.class.getClassLoader(), "templates");
        configuration.setRecognizeStandardFileExtensions(true);
        return configuration;
    }
}
