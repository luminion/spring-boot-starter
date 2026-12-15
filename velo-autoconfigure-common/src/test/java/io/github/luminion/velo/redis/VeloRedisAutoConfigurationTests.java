package io.github.luminion.velo.redis;

import io.github.luminion.velo.condition.OnMissingRedisObjectSerializerCondition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.annotation.Conditional;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 验证 Redis 模板的默认序列化器及对象往返行为。 */
class VeloRedisAutoConfigurationTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DefaultSerializerAutoConfiguration.class, VeloRedisConfiguration.class))
            .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class));

    @Test
    void shouldCreateRedisTemplatesWithJsonValueSerializer() {
        contextRunner
                .withBean("redisSerializer", RedisSerializer.class, GenericJackson2JsonRedisSerializer::new)
                .run(context -> {
                    assertThat(context).doesNotHaveBean("redisTemplate");
                    assertThat(context).hasBean("stringObjectRedisTemplate");

                    RedisTemplate<String, Object> stringObjectRedisTemplate = context.getBean("stringObjectRedisTemplate",
                            RedisTemplate.class);

                    assertThat(stringObjectRedisTemplate.getValueSerializer())
                            .isInstanceOf(GenericJackson2JsonRedisSerializer.class);
                    assertThat(stringObjectRedisTemplate.getKeySerializer()).isInstanceOf(StringRedisSerializer.class);
                });
    }

    @Test
    void shouldUseTheDefaultSerializerBeanWhenNoUserSerializerExists() {
        // 模拟版本模块注册的默认 Bean；模板与缓存通过标准 RedisSerializer<Object> 注入复用。
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean("redisTemplate");
            assertThat(context).hasBean("stringObjectRedisTemplate");

            RedisTemplate<String, Object> stringObjectRedisTemplate = context.getBean("stringObjectRedisTemplate",
                    RedisTemplate.class);

            assertThat(stringObjectRedisTemplate.getValueSerializer())
                    .isInstanceOf(GenericJackson2JsonRedisSerializer.class);
        });
    }

    @Test
    void shouldRoundTripTheDefaultSerializerForPojo() {
        contextRunner.run(context -> {
            RedisSerializer<Object> serializer = context.getBean("stringObjectRedisTemplate", RedisTemplate.class)
                    .getValueSerializer();
            Object value = serializer.deserialize(serializer.serialize(new JsonPayload("ok")));

            assertThat(value).isInstanceOf(JsonPayload.class);
            assertThat(((JsonPayload) value).getName()).isEqualTo("ok");
        });
    }

    @Test
    void shouldSkipRedisTemplatesWhenRedisConnectionFactoryMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VeloRedisConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("redisTemplate");
                    assertThat(context).doesNotHaveBean("stringObjectRedisTemplate");
                    assertThat(context).doesNotHaveBean("stringRedisTemplate");
                });
    }

    @Test
    void shouldSkipRedisTemplatesWhenRedisConnectionFactoriesAreAmbiguous() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        VeloRedisConfiguration.class,
                        RedisAutoConfiguration.class
                ))
                .withBean("primaryRedisConnectionFactory", RedisConnectionFactory.class,
                        () -> mock(RedisConnectionFactory.class))
                .withBean("secondaryRedisConnectionFactory", RedisConnectionFactory.class,
                        () -> mock(RedisConnectionFactory.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("redisTemplate");
                    assertThat(context).doesNotHaveBean("stringObjectRedisTemplate");
                    assertThat(context).doesNotHaveBean("stringRedisTemplate");
                });
    }

    @Test
    void shouldUseRedisSerializerRegisteredByLaterAutoConfiguration() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        VeloRedisConfiguration.class,
                        LateRedisSerializerAutoConfiguration.class
                ))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class));

        runner.run(context -> {
            RedisSerializer<?> redisSerializer = context.getBean("redisSerializer", RedisSerializer.class);
            RedisTemplate<String, Object> stringObjectRedisTemplate = context.getBean("stringObjectRedisTemplate",
                    RedisTemplate.class);

            assertThat(stringObjectRedisTemplate.getValueSerializer()).isSameAs(redisSerializer);
        });
    }

    @Test
    void shouldLeaveBootRedisTemplateUntouchedAndProvideJsonStringObjectTemplate() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        RedisAutoConfiguration.class,
                        VeloRedisConfiguration.class
                ))
                .withBean("redisSerializer", RedisSerializer.class, GenericJackson2JsonRedisSerializer::new)
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .run(context -> {
                    RedisTemplate<Object, Object> redisTemplate = context.getBean("redisTemplate", RedisTemplate.class);
                    assertThat(redisTemplate.getValueSerializer())
                            .isInstanceOf(JdkSerializationRedisSerializer.class);

                    RedisTemplate<String, Object> stringObjectRedisTemplate = context.getBean("stringObjectRedisTemplate",
                            RedisTemplate.class);
                    assertThat(stringObjectRedisTemplate.getValueSerializer())
                            .isInstanceOf(GenericJackson2JsonRedisSerializer.class);
                });
    }

    @Test
    void shouldFailInsteadOfSilentlyUsingJdkWhenNoObjectSerializerExists() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VeloRedisConfiguration.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class);
                });
    }

    @AutoConfiguration(before = VeloRedisConfiguration.class)
    static class DefaultSerializerAutoConfiguration {
        @Bean
        @Conditional(OnMissingRedisObjectSerializerCondition.class)
        RedisSerializer<Object> veloRedisSerializer() {
            return RedisSerializer.json();
        }
    }

    @AutoConfiguration(after = VeloRedisConfiguration.class)
    static class LateRedisSerializerAutoConfiguration {

        @Bean("redisSerializer")
        RedisSerializer<Object> redisSerializer() {
            return new MarkerRedisSerializer();
        }
    }

    static final class MarkerRedisSerializer implements RedisSerializer<Object> {

        @Override
        public byte[] serialize(Object value) throws SerializationException {
            return new byte[0];
        }

        @Override
        public Object deserialize(byte[] bytes) throws SerializationException {
            return null;
        }
    }

    static final class JsonPayload {

        private String name;

        JsonPayload() {
        }

        JsonPayload(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }
}
