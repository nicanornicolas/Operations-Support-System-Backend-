package com.ikonex.ibs_api.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class SwaggerConfig {

    /**
     * Extra servers for the Swagger "Servers" dropdown, comma separated: url|description
     * e.g. SWAGGER_EXTRA_SERVERS=https://api.beesmartbedak.com|Production,http://localhost:8381|Local
     * The first entry is always "/" = the domain Swagger was opened on.
     */
    @Value("${swagger.extra-servers:}")
    private String extraServers;

    @Bean
    public OpenAPI ibsApiInfo() {
        List<Server> servers = new ArrayList<>();
        servers.add(new Server().url("/").description("This server"));
        for (String entry : extraServers.split(",")) {
            if (entry.isBlank()) continue;
            String[] parts = entry.trim().split("\\|", 2);
            servers.add(new Server().url(parts[0].trim())
                    .description(parts.length > 1 ? parts[1].trim() : parts[0].trim()));
        }

        return new OpenAPI()
            .info(new Info()
                .title("IBS API")
                .description("Internet Billing System")
                .version("v1.0.0")
                .contact(new Contact()
                    .name("Backend Team -IBS")
                    .email("info@ikonexsystems.com")
                    .url("https://www.ikonexsystems.com")))
            .components(new Components()
                .addSecuritySchemes("bearerAuth", new SecurityScheme()
                    .name("bearerAuth")
                    .type(SecurityScheme.Type.HTTP)
                    .scheme("bearer")
                    .bearerFormat("JWT")
                    .description("Enter your JWT token")))
            .servers(servers);
    }
}