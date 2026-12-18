package io.github.luminion.velo.boot4;

import io.github.luminion.velo.log.config.VeloLogPatternDefaults;
import org.springframework.boot.EnvironmentPostProcessor;

/**
 * 在 Spring Boot 4 中应用默认文本日志的日期格式。
 *
 * @author luminion
 */
public class VeloLogEnvironmentPostProcessor extends VeloLogPatternDefaults implements EnvironmentPostProcessor {
}
