package io.github.luminion.velo.idempotent.config;

import io.github.luminion.velo.idempotent.IdempotentHandler;
import io.github.luminion.velo.idempotent.VeloIdempotentAutoConfiguration;
import io.github.luminion.velo.idempotent.aspect.IdempotentAspect;
import io.github.luminion.velo.idempotent.support.CaffeineIdempotentHandler;
import io.github.luminion.velo.idempotent.support.RedisIdempotentHandler;
import io.github.luminion.velo.idempotent.support.RedissonIdempotentHandler;
import io.github.luminion.velo.test.TestRedisTemplate;
import io.github.luminion.velo.VeloProperties;
import io.github.luminion.velo.redis.VeloRedisTemplateResolver;
import io.github.luminion.velo.spi.Fingerprinter;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.ResolvableType;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** 验证幂等处理器的默认选择及后端优先级。 */
class VeloIdempotentAutoConfigurationTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    VeloIdempotentRedissonAutoConfiguration.class,
                    VeloIdempotentRedisConfiguration.class,
                    VeloIdempotentCaffeineAutoConfiguration.class,
                    VeloIdempotentAutoConfiguration.class
            ))
            .withUserConfiguration(PropertiesConfiguration.class)
            .withBean(Fingerprinter.class, () -> (target, method, args, prefix, expression) -> "fingerprint");

    @Test
    void shouldCreateDefaultIdempotentHandler() {
        contextRunner
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(CaffeineIdempotentHandler.class));
    }

    @Test
    void shouldPreferRedissonHandlerWhenRedissonAndRedisAreBothAvailable() {
        contextRunner
                .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
                .withBean("redisTemplate", RedisTemplate.class, TestRedisTemplate::new)
                .withBean("stringObjectRedisTemplate", RedisTemplate.class, TestRedisTemplate::new)
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(RedissonIdempotentHandler.class));
    }

    @Test
    void shouldUseNamedRedisTemplateWhenRedissonBackendIsDisabled() {
        contextRunner
                .withPropertyValues("velo.idempotent.backend=redis")
                .withBean("redisTemplate", RedisTemplate.class, TestRedisTemplate::new)
                .withBean("stringObjectRedisTemplate", RedisTemplate.class, TestRedisTemplate::new)
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(RedisIdempotentHandler.class));
    }

    @Test
    void shouldUseCustomNamedRedisTemplateByType() {
        contextRunner
                .withPropertyValues("velo.idempotent.backend=redis")
                .withBean("businessRedisTemplate", RedisTemplate.class, TestRedisTemplate::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(IdempotentHandler.class))
                            .isInstanceOf(RedisIdempotentHandler.class);
                });
    }

    @Test
    void shouldUseCustomNamedRedisTemplateInAutoBackend() {
        contextRunner
                .withBean("businessRedisTemplate", RedisTemplate.class, TestRedisTemplate::new)
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(RedisIdempotentHandler.class));
    }

    @Test
    void shouldPreferPrimaryRedisTemplateWhenMultipleCandidatesExist() {
        contextRunner
                .withPropertyValues("velo.idempotent.backend=redis")
                .withUserConfiguration(MultipleRedisTemplateConfiguration.class)
                .run(context -> {
                    RedisIdempotentHandler handler = (RedisIdempotentHandler) context.getBean(IdempotentHandler.class);
                    assertThat(ReflectionTestUtils.getField(handler, "redisTemplate"))
                            .isSameAs(context.getBean("primaryRedisTemplate"));
                });
    }

    @Test
    void shouldRejectRemovedJdkBackend() {
        contextRunner
                .withPropertyValues("velo.idempotent.backend=jdk")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("velo.idempotent.backend=JDK"));
    }

    @Test
    void shouldUseUserConfiguredHandlerWhenPresent() {
        contextRunner
                .withPropertyValues("velo.idempotent.backend=redisson")
                .withBean(IdempotentHandler.class, CustomIdempotentHandler::new)
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(CustomIdempotentHandler.class));
    }

    @Test
    void shouldFailWhenExplicitBackendDependencyBeanIsMissing() {
        contextRunner
                .withPropertyValues("velo.idempotent.backend=redisson")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }

    @Test
    void shouldCreateAspectWhenCoreDependenciesExist() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        VeloIdempotentRedissonAutoConfiguration.class,
                        VeloIdempotentRedisConfiguration.class,
                        VeloIdempotentCaffeineAutoConfiguration.class,
                        VeloIdempotentAutoConfiguration.class
                ))
                .withBean(VeloProperties.class, VeloProperties::new)
                .withBean(Fingerprinter.class, () -> (target, method, args, prefix, expression) -> "fingerprint")
                .run(context -> assertThat(context).hasSingleBean(IdempotentAspect.class));
    }

    @Test
    void missingCaffeineShouldUseUnavailableHandler() {
        contextRunner.withClassLoader(new FilteredClassLoader("com.github.benmanes.caffeine"))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(IdempotentAspect.class);
                    assertThatThrownBy(() -> context.getBean(IdempotentHandler.class).tryRecord("test", "token", 3000))
                            .isInstanceOf(IllegalStateException.class).hasMessageContaining("No IdempotentHandler");
                });
    }

    @Test
    void disabledFeatureShouldNotCreateHandlerOrAspect() {
        contextRunner.withPropertyValues("velo.idempotent.enabled=false")
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(IdempotentHandler.class).doesNotHaveBean(IdempotentAspect.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(VeloProperties.class)
    static class PropertiesConfiguration {
    }

    static class CustomIdempotentHandler implements IdempotentHandler {

        @Override
        public boolean tryRecord(String key, String token, long timeout) {
            return true;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MultipleRedisTemplateConfiguration {

        @Bean
        @Primary
        RedisTemplate<Object, Object> primaryRedisTemplate() {
            return new TestRedisTemplate();
        }

        @Bean
        RedisTemplate<Object, Object> secondaryRedisTemplate() {
            return new TestRedisTemplate();
        }
    }

    @Test
    void shouldRejectIncompatibleGenericTemplatesAndStringRedisTemplate() {
        contextRunner
                .withUserConfiguration(StringObjectAndStringTemplateConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(IdempotentHandler.class))
                            .isInstanceOf(CaffeineIdempotentHandler.class);
                });
        contextRunner
                .withUserConfiguration(StringObjectAndStringTemplateConfiguration.class)
                .withPropertyValues("velo.idempotent.backend=redis")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("velo.idempotent.backend=REDIS"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRejectIncompatibleFallbackNamedRedisTemplateBeforeAndAfterInstantiation() {
        contextRunner
                .withUserConfiguration(LongFallbackRedisTemplateConfiguration.class)
                .withPropertyValues("velo.idempotent.backend=redis")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("velo.idempotent.backend=REDIS"));

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(
                LongFallbackRedisTemplateConfiguration.class)) {
            assertThat(ctx.getBean("redisTemplate")).isNotNull();
            ResolvableType expected = ResolvableType.forClassWithGenerics(
                    RedisTemplate.class, Object.class, Object.class);
            assertThat(VeloRedisTemplateResolver.isCompatibleBean(ctx.getBeanFactory(), "redisTemplate", expected))
                    .isFalse();
            ObjectProvider<RedisTemplate<Object, Object>> empty = mock(ObjectProvider.class);
            assertThatThrownBy(() -> VeloRedisTemplateResolver.resolve(empty, ctx.getBeanFactory(), expected,
                    RedisTemplate.class.getName(), "redisTemplate"))
                    .isInstanceOf(NoSuchBeanDefinitionException.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class StringObjectAndStringTemplateConfiguration {
        @Bean
        @Primary
        RedisTemplate<String, Object> customTemplate() {
            RedisTemplate<String, Object> template = new RedisTemplate<>();
            template.setConnectionFactory(mock(RedisConnectionFactory.class));
            return template;
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return new StringRedisTemplate(mock(RedisConnectionFactory.class));
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class LongFallbackRedisTemplateConfiguration {
        @Bean
        RedisTemplate<String, Long> redisTemplate() {
            RedisTemplate<String, Long> template = new RedisTemplate<>();
            template.setConnectionFactory(mock(RedisConnectionFactory.class));
            return template;
        }
    }

    @Test
    void shouldSupportCompatibleFactoryBeanAndRejectIncompatibleFactoryBean() {
        contextRunner
                .withUserConfiguration(CompatibleFactoryBeanConfiguration.class)
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(RedisIdempotentHandler.class));
        contextRunner
                // Spring 在 allowEagerInit=false 条件阶段通过 factoryBeanObjectType 识别 FactoryBean<Object> 的产品类型。
                .withBean("redisTemplate", ObjectRedisTemplateFactoryBean.class, ObjectRedisTemplateFactoryBean::new,
                        bd -> bd.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, RedisTemplate.class))
                .run(context -> assertThat(context.getBean(IdempotentHandler.class))
                        .isInstanceOf(RedisIdempotentHandler.class));
        contextRunner
                .withUserConfiguration(IncompatibleFactoryBeanConfiguration.class)
                .withPropertyValues("velo.idempotent.backend=redis")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("velo.idempotent.backend=REDIS"));
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(
                IncompatibleFactoryBeanConfiguration.class)) {
            assertThat(ctx.getBean("redisTemplate")).isNotNull();
            ResolvableType expected = ResolvableType.forClassWithGenerics(
                    RedisTemplate.class, Object.class, Object.class);
            assertThat(VeloRedisTemplateResolver.isCompatibleBean(ctx.getBeanFactory(), "redisTemplate", expected))
                    .isFalse();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CompatibleFactoryBeanConfiguration {
        @Bean
        FactoryBean<RedisTemplate<Object, Object>> redisTemplate() {
            return new FactoryBean<RedisTemplate<Object, Object>>() {
                @Override
                public RedisTemplate<Object, Object> getObject() {
                    return new TestRedisTemplate();
                }

                @Override
                public Class<?> getObjectType() {
                    return RedisTemplate.class;
                }
            };
        }
    }

    static class ObjectRedisTemplateFactoryBean implements FactoryBean<Object> {
        @Override
        public Object getObject() {
            return new TestRedisTemplate();
        }

        @Override
        public Class<?> getObjectType() {
            return RedisTemplate.class;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class IncompatibleFactoryBeanConfiguration {
        @Bean
        FactoryBean<RedisTemplate<String, Long>> redisTemplate() {
            return new FactoryBean<RedisTemplate<String, Long>>() {
                @Override
                public RedisTemplate<String, Long> getObject() {
                    RedisTemplate<String, Long> template = new RedisTemplate<>();
                    template.setConnectionFactory(mock(RedisConnectionFactory.class));
                    return template;
                }

                @Override
                public Class<?> getObjectType() {
                    return RedisTemplate.class;
                }
            };
        }
    }
}
