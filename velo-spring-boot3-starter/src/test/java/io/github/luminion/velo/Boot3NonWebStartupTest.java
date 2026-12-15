package io.github.luminion.velo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.luminion.velo.log.annotation.CostLog;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.util.ClassUtils;

/**
 * 在仅引入 Starter 的类路径上验证普通方法日志和链路追踪。
 *
 * @author luminion
 */
class Boot3NonWebStartupTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void startsAndTracesWithoutSpringWeb(boolean loggingEnabled) {
        assertFalse(ClassUtils.isPresent("org.springframework.web.bind.annotation.ResponseBody", getClass().getClassLoader()));
        SpringApplication application = new SpringApplication(TestApplication.class);
        application.setRegisterShutdownHook(false);
        try (ConfigurableApplicationContext context = application.run(
                "--spring.main.banner-mode=off", "--velo.banner.enabled=false", "--velo.log.enabled=" + loggingEnabled)) {
            assertNotNull(context.getBean(LoggedService.class).traceId());
            assertNull(MDC.get("traceId"));
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
        @Bean
        LoggedService loggedService() {
            return new LoggedService();
        }
    }

    static class LoggedService {
        @CostLog
        public String traceId() {
            return MDC.get("traceId");
        }
    }
}
