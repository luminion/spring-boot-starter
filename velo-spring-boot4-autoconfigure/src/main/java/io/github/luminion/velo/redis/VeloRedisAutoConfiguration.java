package io.github.luminion.velo.redis;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;

/**
 * Spring Boot 4 Redis 自动配置入口。
 *
 * @author luminion
 * @since 1.3.1
 */
@AutoConfiguration(afterName = {
        VeloRedisAutoConfiguration.REDIS_AUTO_CONFIGURATION,
        "org.redisson.spring.starter.RedissonAutoConfiguration",
        "org.redisson.spring.starter.RedissonAutoConfigurationV2",
        "org.redisson.spring.starter.RedissonAutoConfigurationV4"
})
@ConditionalOnClass(name = {
        "org.springframework.data.redis.core.RedisOperations",
        "org.springframework.data.redis.connection.RedisConnectionFactory"
})
@ConditionalOnProperty(prefix = "velo.redis", name = "enabled", havingValue = "true", matchIfMissing = true)
@Import(VeloRedisConfiguration.class)
public class VeloRedisAutoConfiguration {
    static final String REDIS_AUTO_CONFIGURATION =
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration";
}
