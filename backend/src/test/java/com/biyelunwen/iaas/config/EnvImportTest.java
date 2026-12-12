package com.biyelunwen.iaas.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EnvImportTest {

    @Configuration
    static class EmptyConfig {
    }

    @TempDir
    Path tempDir;

    @Test
    void applicationYmlDeclaresOptionalRootDotEnvImport() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("application", new ClassPathResource("application.yml"));
        assertThat(sources).isNotEmpty();

        Object import0 = sources.get(0).getProperty("spring.config.import[0]");
        Object import1 = sources.get(0).getProperty("spring.config.import[1]");
        String joined = String.valueOf(import0) + "," + String.valueOf(import1);
        assertThat(joined).contains("../.env[.properties]");
    }

    @Test
    void springConfigImportReadsDotEnvPropertiesIntoDatasourcePassword() throws Exception {
        Path envFile = tempDir.resolve(".env");
        Files.writeString(envFile, "MYSQL_PASSWORD=TestEnvPassFromDotEnv2026\n");

        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(EmptyConfig.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.config.import=optional:file:" + envFile.toAbsolutePath() + "[.properties]",
                        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration"
                )
                .run()) {
            assertThat(ctx.getEnvironment().getProperty("spring.datasource.password"))
                    .isEqualTo("TestEnvPassFromDotEnv2026");
        }
    }
}
