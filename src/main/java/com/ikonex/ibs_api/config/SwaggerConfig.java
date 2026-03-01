/*
package com.ikonex.ibs_api.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.*;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI ibsApiInfo() {
        return new OpenAPI()
                .info(new Info()
                        .title("IBS API")
                        .description("Internet Billing System - REST API Documentation")
                        .version("v1.0.0")
                        .contact(new Contact()
                                .name("IBS Backend Team")
                                .email("dev@ibs.com")))
                .servers(List.of(
                        new Server().url("http://localhost:8080").description("Local Dev Server")
                ));
    }
}

*/