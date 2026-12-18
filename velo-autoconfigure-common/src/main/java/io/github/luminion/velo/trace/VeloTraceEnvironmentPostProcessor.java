package io.github.luminion.velo.trace;

import org.springframework.boot.env.EnvironmentPostProcessor;

/**
 * 在 Spring Boot 2 和 3 中应用默认日志级别中的 TraceId。
 *
 * @author luminion
 */
public class VeloTraceEnvironmentPostProcessor extends VeloTracePatternDefaults implements EnvironmentPostProcessor {
}
