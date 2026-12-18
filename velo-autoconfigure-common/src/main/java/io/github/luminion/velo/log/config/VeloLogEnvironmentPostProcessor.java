package io.github.luminion.velo.log.config;

import org.springframework.boot.env.EnvironmentPostProcessor;

/**
 * 在 Spring Boot 2 和 3 中应用默认文本日志的日期格式。
 *
 * @author luminion
 */
public class VeloLogEnvironmentPostProcessor extends VeloLogPatternDefaults implements EnvironmentPostProcessor {
}
