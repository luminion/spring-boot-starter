package io.github.luminion.velo.autoconfigure;

import io.github.luminion.velo.cache.VeloCacheAutoConfiguration;
import io.github.luminion.velo.mybatisplus.VeloMybatisPlusAutoConfiguration;
import io.github.luminion.velo.redis.VeloRedisAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.redisson.api.RedissonClient;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 验证缺少可选依赖时，相关自动配置能够安全跳过。 */
class OptionalDependencyIsolationTest {

    private static final String REDIS_AUTO_CONFIGURATION =
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration";
    private static final String REDISSON_AUTO_CONFIGURATION = "org.redisson.spring.starter.RedissonAutoConfigurationV4";

    @Test
    void respectsRedisExclusionOnApplication() {
        new ApplicationContextRunner()
                .withUserConfiguration(WithoutRedis.class)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(RedisConnectionFactory.class)
                        .doesNotHaveBean("redisTemplate"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void respectsRedisExclusionInProperties(boolean enabled) {
        new ApplicationContextRunner()
                .withUserConfiguration(WithoutRedisson.class)
                .withPropertyValues("spring.autoconfigure.exclude=" + REDIS_AUTO_CONFIGURATION,
                        "velo.redis.enabled=" + enabled, "velo.cache.enabled=" + enabled)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(RedisConnectionFactory.class)
                        .doesNotHaveBean("redisTemplate"));
    }

    @Test
    void keepsStringObjectTemplateForUserConnectionFactoryWhenBootRedisIsExcluded() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        new ApplicationContextRunner()
                .withUserConfiguration(WithoutRedis.class)
                // Spring Data DataRedisRepositoriesAutoConfiguration 原生硬依赖名为 redisTemplate 的 Bean。
                .withPropertyValues("spring.data.redis.repositories.enabled=false")
                .withBean(RedisConnectionFactory.class, () -> factory)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(RedisConnectionFactory.class);
                    assertThat(context).doesNotHaveBean("redisTemplate");
                    assertThat(context.getBean("stringObjectRedisTemplate", RedisTemplate.class).getConnectionFactory())
                            .isSameAs(factory);
                });
    }

    @Test
    void shouldSkipRedisWhenLoadedStandaloneWithoutBootRedis() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VeloRedisAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean("redisTemplate")
                        .doesNotHaveBean("stringObjectRedisTemplate"));
    }

    @Test
    void shouldPreserveRedissonConnectionFactoryWithAndWithoutBootRedis() {
        RedissonClient redisson = mock(RedissonClient.class);
        new ApplicationContextRunner()
                .withUserConfiguration(WithAllAutoConfig.class)
                .withBean(RedissonClient.class, () -> redisson)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    RedisConnectionFactory factory = context.getBean(RedisConnectionFactory.class);
                    assertThat(factory).isInstanceOf(RedissonConnectionFactory.class);
                    RedisTemplate<?, ?> template = context.getBean("stringObjectRedisTemplate", RedisTemplate.class);
                    assertThat(template.getConnectionFactory()).isSameAs(factory);
                    assertThat(template.getValueSerializer()).isSameAs(context.getBean("veloRedisSerializer", RedisSerializer.class));
                });
        new ApplicationContextRunner()
                .withUserConfiguration(WithAllAutoConfig.class)
                .withPropertyValues("spring.autoconfigure.exclude=" + REDIS_AUTO_CONFIGURATION)
                .withBean(RedissonClient.class, () -> redisson)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    RedisConnectionFactory factory = context.getBean(RedisConnectionFactory.class);
                    assertThat(factory).isInstanceOf(RedissonConnectionFactory.class);
                    RedisTemplate<?, ?> template = context.getBean("stringObjectRedisTemplate", RedisTemplate.class);
                    assertThat(template.getConnectionFactory()).isSameAs(factory);
                });
    }

    @EnableAutoConfiguration
    static class WithAllAutoConfig {
    }

    @EnableAutoConfiguration(excludeName = {REDIS_AUTO_CONFIGURATION, REDISSON_AUTO_CONFIGURATION})
    static class WithoutRedis {
    }

    @EnableAutoConfiguration(excludeName = REDISSON_AUTO_CONFIGURATION)
    static class WithoutRedisson {
    }

    @Test
    void shouldSkipRedisWhenOptionalLibraryIsMissing() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader("org.springframework.data.redis"))
                .withConfiguration(AutoConfigurations.of(VeloRedisAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("redisTemplate");
                });
    }

    @Test
    void shouldSkipMybatisPlusWhenOptionalLibraryIsMissing() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader("com.baomidou.mybatisplus"))
                .withConfiguration(AutoConfigurations.of(VeloMybatisPlusAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void shouldSkipRedisCacheWhenOptionalLibraryIsMissing() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader("org.springframework.data.redis"))
                .withConfiguration(AutoConfigurations.of(VeloCacheAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed());
    }
}
