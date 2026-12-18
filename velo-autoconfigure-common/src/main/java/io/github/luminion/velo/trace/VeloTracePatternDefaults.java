package io.github.luminion.velo.trace;

import java.util.Collections;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * 默认日志级别中的 TraceId，由各版本的环境后处理器在配置文件加载后应用。
 *
 * @author luminion
 */
public abstract class VeloTracePatternDefaults implements Ordered {

    private static final String PROPERTY_SOURCE_NAME = "veloTraceLoggingPattern";

    private static final String LOG_LEVEL_PATTERN_PROPERTY = "logging.pattern.level";

    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }

    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean enabled = TraceEnabledCondition.isEnabled(environment);
        boolean patternEnabled = TraceEnabledCondition.property(environment, "logging-pattern-enabled", Boolean.class, true);
        if (!enabled
                || !patternEnabled
                || environment.containsProperty(LOG_LEVEL_PATTERN_PROPERTY)
                || environment.containsProperty("LOG_LEVEL_PATTERN")) {
            return;
        }
        // 此处理器只把 traceId 追加到默认 level pattern，不改变已有日期配置。
        String mdcKey = TraceEnabledCondition.property(environment, "mdc-key", String.class, "traceId");
        String levelPattern = "%5p [%X{" + mdcKey + "}]";
        environment.getPropertySources().addLast(new MapPropertySource(
                PROPERTY_SOURCE_NAME, Collections.singletonMap(LOG_LEVEL_PATTERN_PROPERTY, levelPattern)));
    }
}
