package io.github.luminion.velo.autoconfigure;

import io.github.luminion.velo.boot4.VeloModeEnvironmentPostProcessor;
import io.github.luminion.velo.boot4.VeloLogEnvironmentPostProcessor;
import io.github.luminion.velo.boot4.VeloTraceEnvironmentPostProcessor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.support.EnvironmentPostProcessorsFactory;
import org.springframework.boot.logging.DeferredLogs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 Spring Boot 4 自动配置导入清单及旧配置类的排除情况。 */
class Boot4AutoConfigurationImportsTest {

    @Test
    void loadsVeloProcessorsInOrderAfterConfigData() {
        EnvironmentPostProcessorsFactory factory =
                EnvironmentPostProcessorsFactory.fromSpringFactories(getClass().getClassLoader());
        List<EnvironmentPostProcessor> processors =
                factory.getEnvironmentPostProcessors(new DeferredLogs(), new DefaultBootstrapContext());

        assertThat(processors).extracting(Object::getClass).containsSubsequence(
                ConfigDataEnvironmentPostProcessor.class,
                VeloModeEnvironmentPostProcessor.class,
                VeloLogEnvironmentPostProcessor.class,
                VeloTraceEnvironmentPostProcessor.class);
    }

    @Test
    void shouldExposeNormalizedAutoConfigurationImports() throws IOException {
        try (InputStream inputStream = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(
                        "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
            assertNotNull(inputStream);
            String imports = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);

            assertTrue(imports.contains("io.github.luminion.velo.idempotent.VeloIdempotentAutoConfiguration"));
            assertTrue(imports.contains("io.github.luminion.velo.lock.VeloLockAutoConfiguration"));
            assertTrue(imports.contains("io.github.luminion.velo.ratelimit.VeloRateLimitAutoConfiguration"));
            assertTrue(imports.contains("io.github.luminion.velo.mybatisplus.VeloMybatisPlusAutoConfiguration"));
            assertTrue(imports.contains("io.github.luminion.velo.redis.VeloRedisAutoConfiguration"));
            assertTrue(imports.contains("io.github.luminion.velo.feign.VeloFeignAutoConfiguration"));
            assertFalse(imports.contains("io.github.luminion.velo.excel."));
            assertTrue(imports.contains("io.github.luminion.velo.jackson.VeloJacksonAutoConfiguration"));
            assertTrue(!imports.contains("io.github.luminion.velo.webflux."));
            assertTrue(!imports.contains("VeloIdempotentConfig"));
            assertTrue(!imports.contains("VeloLockConfig"));
            assertTrue(!imports.contains("VeloRateLimitConfig"));
            assertTrue(!imports.contains("VeloJacksonConfig"));
            assertTrue(!imports.contains("VeloRedisConfig"));
            assertTrue(!imports.contains("VeloMybatisPlusConfig"));
            assertTrue(!imports.contains("WebMvcEnhanceConfigurer"));
        }
    }
}
