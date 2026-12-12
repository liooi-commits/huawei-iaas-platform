package com.biyelunwen.iaas.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnExpression("'true'.equalsIgnoreCase('${iaas.swagger.enabled:false}') and 'mock'.equalsIgnoreCase('${cloud.mode:mock}')")
public class OpenApiConfig {

    @Bean
    public OpenAPI iaasOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("华为云轻量化 IaaS 资源管控平台 API")
                        .description("基于 Spring Boot 3 与华为云 SDK 的轻量化 IaaS 管控平台接口文档")
                        .version("0.1.0"));
    }
}
