package io.github.luminion.velo.core;

import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;

/**
 * 在 Spring Boot 2 和 3 中应用无侵入模式的低优先级默认值。
 *
 * @author luminion
 */
public class VeloModeEnvironmentPostProcessor extends VeloModeDefaults implements EnvironmentPostProcessor {

    public VeloModeEnvironmentPostProcessor(DeferredLogFactory logFactory) {
        super(logFactory);
    }
}
