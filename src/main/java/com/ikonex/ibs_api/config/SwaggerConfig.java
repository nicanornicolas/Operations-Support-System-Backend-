package com.ikonex.ibs_api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;

import java.util.List;

@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI ibsApiInfo() {

        return new OpenAPI()

            .info(new Info()
                .title("IBS API")
                .description("Internet Billing System")
                .version("v1.0.0")
                .contact(new Contact()
                    .name("Backend Team -IBS")
                    .email("info@ikonexsystems.com")
                    .url("https://www.ikonexsystems.com")
                )
            )

            .components(new Components()
                .addSecuritySchemes(
                    "bearerAuth",
                    new SecurityScheme()
                        .name("bearerAuth")
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Enter your JWT token")
                )
            )
            .servers(List.of(
                new Server().url("https://api.beesmartbedak.com").description("Production Gateway"),
                new Server().url("http://localhost:8381").description("Local Development")
            ));
    }
}
