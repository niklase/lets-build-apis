package com.zuunr.dcentb;

import com.zuunr.dcentb.http.HttpController;
import com.zuunr.dcentb.http.SwaggerController;
import com.zuunr.dcentb.rest.controller.Controller;
import com.zuunr.dcentb.rest.controller.RequestHandlerProvider;
import com.zuunr.dcentb.rest.controller.SystemApiClient;
import com.zuunr.dcentb.spring.DcentbApplicationContextHolder;
import com.zuunr.dcentb.spring.DcentbSelfUrlProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;

import java.io.IOException;

@AutoConfiguration
public class DcentbAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DcentbApplicationContextHolder dcentbApplicationContextHolder() {
        return new DcentbApplicationContextHolder();
    }

    @Bean
    @ConditionalOnMissingBean
    public RequestHandlerProvider requestHandlerProvider(
            // No bundled default: dcentb carries no API-specific OpenAPI document of its own -
            // every real app (e.g. dcentb-students-demo, dcentb-todo-demo) sets this explicitly
            // in its own application.properties. Spring fails fast at startup with a clear
            // "Could not resolve placeholder 'dcentb.openapi.file'" if it's left unset.
            @Value("${dcentb.openapi.file}") Resource resource,
            @Value("${dcentb.mongodb.connection:mongodb://admin:adminpassword@localhost:27017/?authSource=admin}") String mongodbConnectionString,
            @Value("${dcentb.mongodb.db:}") String databaseName,
            @Value("${dcentb.oidc.schemes-json:[]}") String oidcSchemesJson
    ) throws IOException {
        return new RequestHandlerProvider(resource, mongodbConnectionString, databaseName, oidcSchemesJson);
    }

    @Bean
    @ConditionalOnMissingBean
    public Controller dcentbController(RequestHandlerProvider requestHandlerProvider) {
        return new Controller(requestHandlerProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public SystemApiClient systemApiClient(Controller controller) {
        return new SystemApiClient(controller);
    }

    @Bean
    @ConditionalOnMissingBean
    public DcentbSelfUrlProvider dcentbSelfUrlProvider(
            @Value("${dcentb.selfBaseUrl:http://localhost:8080}") String selfBaseUrl) {
        return new DcentbSelfUrlProvider(selfBaseUrl);
    }

    @Bean
    @ConditionalOnMissingBean
    public HttpController httpController(Controller controller) {
        return new HttpController(controller);
    }

    @Bean
    @ConditionalOnMissingBean
    public SwaggerController swaggerController(
            @Value("${dcentb.openapi.file}") Resource openapiResource) {
        return new SwaggerController(openapiResource);
    }
}