package io.github.luminion.velo.boot4;

import io.github.luminion.velo.core.VeloModeDefaults;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;

/**
 * 在 Spring Boot 4 中应用无侵入模式的低优先级默认值。
 *
 * @author luminion
 */
public class VeloModeEnvironmentPostProcessor extends VeloModeDefaults implements EnvironmentPostProcessor {

    public VeloModeEnvironmentPostProcessor(DeferredLogFactory logFactory) {
        super(logFactory);
    }
}
