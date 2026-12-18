package io.github.luminion.velo.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * 通过真实启动流程验证配置文件加载、Velo 默认值与日志初始化的顺序。
 *
 * @author luminion
 */
@ExtendWith(OutputCaptureExtension.class)
class Boot4EnvironmentPostProcessorTest {

    private static final TestPropertyValues CLEAN_LOGGING = TestPropertyValues.of(
            "LOG_DATEFORMAT_PATTERN=", "LOG_LEVEL_PATTERN=");

    @Test
    void appliesDateAndTracePatternsBeforeLoggingStarts(CapturedOutput output) {
        CLEAN_LOGGING.applyToSystemProperties(() -> {
            try (ConfigurableApplicationContext context = application().run();
                    MDC.MDCCloseable trace = MDC.putCloseable("traceId", "0123456789abcdef0123456789abcdef")) {
                ConfigurableEnvironment environment = context.getEnvironment();
                assertThat(environment.getProperty("logging.pattern.dateformat")).isEqualTo("yyyy-MM-dd HH:mm:ss.SSS");
                assertThat(environment.getProperty("logging.pattern.level")).isEqualTo("%5p [%X{traceId}]");
                LoggerFactory.getLogger(getClass()).error("trace pattern test");
                assertThat(output.getAll()).containsPattern(
                        "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} ERROR \\[0123456789abcdef0123456789abcdef] .*trace pattern test");
            }
        });
    }

    @Test
    void readsConfigDataBeforeApplyingNonInvasiveDefaults(CapturedOutput output) {
        CLEAN_LOGGING.applyToSystemProperties(() -> {
            SpringApplication application = application();
            application.setDefaultProperties(Collections.singletonMap("velo.jackson.enabled", "true"));
            try (ConfigurableApplicationContext context = application.run("--spring.config.name=velo-non-invasive")) {
                ConfigurableEnvironment environment = context.getEnvironment();
                assertThat(environment.getProperty("velo.redis.enabled")).isEqualTo("false");
                assertThat(environment.getProperty("velo.cache.enabled")).isEqualTo("true");
                assertThat(environment.getProperty("velo.jackson.enabled")).isEqualTo("true");
                assertThat(environment.getProperty("logging.pattern.dateformat")).isNull();
                assertThat(environment.getProperty("logging.pattern.level")).isNull();
                assertThat(output.getAll()).containsOnlyOnce("无侵入模式已启用");
            }
        });
    }

    @Test
    void explicitTraceSettingsCanOverrideNonInvasiveMode() {
        CLEAN_LOGGING.applyToSystemProperties(() -> {
            try (ConfigurableApplicationContext context = application().run(
                    "--spring.config.name=velo-non-invasive", "--velo.trace.enabled=true")) {
                ConfigurableEnvironment environment = context.getEnvironment();
                assertThat(environment.getProperty("logging.pattern.level")).isEqualTo("%5p [%X{requestId}]");
                assertThat(environment.getProperty("logging.pattern.dateformat")).isNull();
            }
        });
    }

    @Test
    void keepsApplicationLoggingPatterns() {
        CLEAN_LOGGING.applyToSystemProperties(() -> {
            try (ConfigurableApplicationContext context = application().run(
                    "--logging.pattern.dateformat=HH:mm:ss", "--logging.pattern.level=%-5level")) {
                ConfigurableEnvironment environment = context.getEnvironment();
                assertThat(environment.getProperty("logging.pattern.dateformat")).isEqualTo("HH:mm:ss");
                assertThat(environment.getProperty("logging.pattern.level")).isEqualTo("%-5level");
            }
        });
    }

    private static SpringApplication application() {
        SpringApplication application = new SpringApplication(TestApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setRegisterShutdownHook(false);
        return application;
    }

    static class TestApplication {
    }
}
