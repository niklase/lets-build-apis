package com.zuunr.dcentb.rest.processor.apimodel;

import com.zuunr.dcentb.rest.processor.Processor;
import com.zuunr.dcentb.rest.util.CollectionNameProvider;
import com.zuunr.dcentb.spring.DcentbApplicationContextHolder;
import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import org.springframework.context.ApplicationContext;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Shared convention-based resolution used by both ItemDecoratorProcessor (and, through
 * it, CollectionItemsDecoratorProcessor) and CollectionDecoratorProcessor: given the
 * app's configured "x-dcentb.decoratorBasePackage" and the operation's collection name,
 * resolve the app-provided decorator class of the given simple name
 * (e.g. "ItemDecorator" or "CollectionDecorator") for that collection - as a Spring bean
 * if one is registered, otherwise reflectively via the (JsonValue) constructor
 * convention. Returns null when no base package is configured or no matching class
 * exists; a matching class that's shaped wrong still fails loudly.
 */
final class DecoratorResolver {

    private DecoratorResolver() {
    }

    static Processor resolve(JsonValue config, String decoratorSimpleClassName) {
        JsonObject fullConfig = config.getJsonObject();
        String basePackage = fullConfig.get(Processor.X_DCENTB, JsonObject.EMPTY)
                .get("decoratorBasePackage", JsonValue.NULL).getString();
        if (basePackage == null || basePackage.isBlank()) {
            return null;
        }

        String commonName = CollectionNameProvider.getCollectionName(fullConfig);
        String packageSuffix = Arrays.stream(commonName.split("/"))
                .map(segment -> segment.replace("-", "_"))
                .collect(Collectors.joining("."));
        String fullyQualifiedClassName = basePackage + ".collections." + packageSuffix + "." + decoratorSimpleClassName;

        try {
            Class<?> decoratorClass = Class.forName(fullyQualifiedClassName);
            Class<? extends Processor> processorClass = decoratorClass.asSubclass(Processor.class);

            ApplicationContext applicationContext = DcentbApplicationContextHolder.get();
            if (applicationContext != null) {
                Processor springManagedBean = applicationContext.getBeanProvider(processorClass).getIfAvailable();
                if (springManagedBean != null) {
                    return springManagedBean;
                }
            }

            return config.as(processorClass);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }
}
