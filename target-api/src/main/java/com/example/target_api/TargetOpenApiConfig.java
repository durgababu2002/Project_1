package com.example.target_api;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TargetOpenApiConfig {

    @Bean
    public OpenAPI targetOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Resilience Target Microservice API")
                        .version("v2")
                        .description("Mock product catalog microservice with fault injection and Resilience4j Circuit Breaker / Bulkhead / Retry protection."));
    }
}
