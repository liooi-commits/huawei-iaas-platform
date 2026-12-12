package com.biyelunwen.iaas.config;

import com.biyelunwen.iaas.common.GlobalExceptionHandler;
import com.biyelunwen.iaas.controller.HealthController;
import com.biyelunwen.iaas.security.AuthInterceptor;
import com.biyelunwen.iaas.security.JwtProperties;
import com.biyelunwen.iaas.security.JwtTokenProvider;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SwaggerAccessControlTest {

    @Test
    void openApiBeanOnlyCreatedWhenSwaggerEnabledAndMockMode() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(OpenApiConfig.class);

        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(OpenApiConfig.class));

        runner.withPropertyValues("iaas.swagger.enabled=true", "cloud.mode=huaweicloud")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(OpenApiConfig.class));

        runner.withPropertyValues("iaas.swagger.enabled=true", "cloud.mode=mock")
                .run(ctx -> assertThat(ctx).hasBean("iaasOpenAPI"));
    }

    @Nested
    @WebMvcTest(controllers = HealthController.class)
    @Import({
            WebMvcConfig.class,
            AuthInterceptor.class,
            JwtTokenProvider.class,
            JwtProperties.class,
            CloudProperties.class,
            GlobalExceptionHandler.class
    })
    class DefaultSwaggerDisabledMvcTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private Environment environment;

        @MockBean
        private StringRedisTemplate stringRedisTemplate;

        @Test
        void swaggerEndpointsReturn404AndSpringdocDisabledByDefault() throws Exception {
            assertThat(environment.getProperty("springdoc.api-docs.enabled", Boolean.class, true)).isFalse();
            assertThat(environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class, true)).isFalse();

            mockMvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
            mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
            mockMvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @WebMvcTest(controllers = HealthController.class)
    @Import({
            WebMvcConfig.class,
            AuthInterceptor.class,
            JwtTokenProvider.class,
            JwtProperties.class,
            CloudProperties.class,
            GlobalExceptionHandler.class
    })
    @TestPropertySource(properties = {
            "iaas.swagger.enabled=true",
            "cloud.mode=huaweicloud"
    })
    class HuaweiCloudModeBlocksSwaggerEvenIfFlagTrueTest {

        @Autowired
        private MockMvc mockMvc;

        @MockBean
        private StringRedisTemplate stringRedisTemplate;

        @Test
        void swaggerEndpointsStillReturn404InHuaweiCloudMode() throws Exception {
            mockMvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
            mockMvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        }
    }
}
