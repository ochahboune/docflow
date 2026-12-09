package io.docflow.app.legacy.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
public class OpenApiConfig {

    @Bean
    public OpenAPI docflowOpenAPI() {
        return new OpenAPI()
            .info(new Info()
                .title("Docflow API")
                .version("1.0.0-SNAPSHOT")
                .description("Document transformation and validation server — " +
                    "projects, transformations, mapping generation, document processing, records and exports."));
    }
}
