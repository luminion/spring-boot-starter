package io.github.luminion.velo.boot4;

import io.github.luminion.velo.trace.VeloTracePatternDefaults;
import org.springframework.boot.EnvironmentPostProcessor;

/**
 * 在 Spring Boot 4 中应用默认日志级别中的 TraceId。
 *
 * @author luminion
 */
public class VeloTraceEnvironmentPostProcessor extends VeloTracePatternDefaults implements EnvironmentPostProcessor {
}
