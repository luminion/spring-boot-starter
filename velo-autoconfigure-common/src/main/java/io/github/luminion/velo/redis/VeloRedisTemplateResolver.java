package io.github.luminion.velo.redis;

import java.lang.reflect.WildcardType;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.ResolvableType;
import org.springframework.util.ClassUtils;

/**
 * 统一解析 Velo Redis 功能使用的模板 Bean。
 *
 * <p>优先使用唯一候选或唯一 {@code @Primary} 候选；无法通过类型唯一确定时，
 * 兼容使用约定的默认 Bean 名称。该类不会在多个候选中随机选择。
 *
 * @author luminion
 * @since 1.3.1
 */
public final class VeloRedisTemplateResolver {

    private VeloRedisTemplateResolver() {
    }

    /**
     * 解析 Redis 模板候选 Bean。
     *
     * @param provider         按目标模板类型注入的候选提供器
     * @param beanFactory      Bean 工厂，用于默认名称兜底
     * @param beanTypeName     目标模板类型名称，仅用于异常信息
     * @param fallbackBeanName 兼容旧版本的默认 Bean 名称
     * @param <T>              模板类型
     * @return 选中的模板 Bean
     */
    public static <T> T resolve(ObjectProvider<T> provider,
                                ListableBeanFactory beanFactory,
                                String beanTypeName,
                                String fallbackBeanName) {
        return resolve(provider, beanFactory, ResolvableType.NONE, beanTypeName, fallbackBeanName);
    }

    /**
     * 解析 Redis 模板候选 Bean，并在按默认名称兜底时校验声明泛型与目标类型兼容。
     *
     * @param provider         按目标模板类型注入的候选提供器
     * @param beanFactory      Bean 工厂，用于默认名称兜底
     * @param expectedType     期望的模板类型（含泛型）；为 {@link ResolvableType#NONE} 时按 {@code beanTypeName} 解析原始类型
     * @param beanTypeName     目标模板类型名称，用于异常信息及原始类型回退
     * @param fallbackBeanName 兼容旧版本的默认 Bean 名称
     * @param <T>              模板类型
     * @return 选中的模板 Bean
     */
    @SuppressWarnings("unchecked")
    public static <T> T resolve(ObjectProvider<T> provider,
                                ListableBeanFactory beanFactory,
                                ResolvableType expectedType,
                                String beanTypeName,
                                String fallbackBeanName) {
        try {
            T candidate = provider.getIfUnique();
            if (candidate != null) {
                return candidate;
            }
        } catch (NoUniqueBeanDefinitionException ex) {
            throw new IllegalStateException("无法唯一确定 Velo Redis 模板 Bean（类型：" + beanTypeName + "）", ex);
        }

        ResolvableType targetType = expectedType != null && expectedType != ResolvableType.NONE
                ? expectedType : resolveRawType(beanTypeName);
        if (beanFactory.containsBean(fallbackBeanName)
                && (targetType == ResolvableType.NONE || isCompatibleBean(beanFactory, fallbackBeanName, targetType))) {
            return (T) beanFactory.getBean(fallbackBeanName);
        }

        throw new NoSuchBeanDefinitionException(beanTypeName,
                "未找到唯一的 Velo Redis 模板 Bean，且默认 Bean 名称不存在或不兼容：" + fallbackBeanName);
    }

    /**
     * 构造期望的模板 {@link ResolvableType}。
     */
    public static ResolvableType resolvableType(Class<?> rawType, Class<?>[] generics) {
        if (generics == null || generics.length == 0) {
            return ResolvableType.forClass(rawType);
        }
        return ResolvableType.forClassWithGenerics(rawType, generics);
    }

    /**
     * 判断指定名称的 Bean 是否与期望类型（含声明泛型）兼容。
     * <p>
     * 优先检查 {@link BeanDefinition} 的声明泛型，避免 Bean 实例化后因运行时泛型擦除误匹配。
     */
    public static boolean isCompatibleBean(ListableBeanFactory beanFactory,
                                           String beanName,
                                           ResolvableType expectedType) {
        if (beanFactory == null || !beanFactory.containsBean(beanName)) {
            return false;
        }
        // 无泛型目标（如 StringRedisTemplate）不存在擦除问题，直接沿用 Spring 原生匹配（含各类 FactoryBean）。
        if (!expectedType.hasGenerics()) {
            return beanFactory.isTypeMatch(beanName, expectedType);
        }
        String definitionName = BeanFactoryUtils.transformedBeanName(beanName);
        BeanDefinition definition = findBeanDefinition(beanFactory, definitionName);
        if (definition != null) {
            ResolvableType declared = definition.getResolvableType();
            if (declared != ResolvableType.NONE) {
                Class<?> rawExpected = expectedType.resolve();
                declared = unwrapFactoryBeanProduct(beanName, rawExpected, declared);
                Class<?> rawDeclared = declared.resolve();
                // 仅当声明类型明确是目标原始类型的子类型时校验泛型，避免误拒 FactoryBean<Object>（如 ProxyFactoryBean）。
                if (rawExpected != null && rawDeclared != null
                        && rawExpected.isAssignableFrom(rawDeclared)
                        && !isCompatibleType(expectedType, declared)) {
                    return false;
                }
            }
        }
        return beanFactory.isTypeMatch(beanName, expectedType);
    }

    private static ResolvableType unwrapFactoryBeanProduct(String beanName,
                                                           Class<?> rawExpected,
                                                           ResolvableType declared) {
        if (rawExpected == null || BeanFactoryUtils.isFactoryDereference(beanName)
                || FactoryBean.class.isAssignableFrom(rawExpected)) {
            return declared;
        }
        Class<?> rawDeclared = declared.resolve();
        if (rawDeclared != null && FactoryBean.class.isAssignableFrom(rawDeclared)) {
            return declared.as(FactoryBean.class).getGeneric(0);
        }
        return declared;
    }

    private static boolean isCompatibleType(ResolvableType expectedType, ResolvableType declared) {
        Class<?> rawExpected = expectedType.resolve();
        Class<?> rawDeclared = declared.resolve();
        if (rawExpected == null || rawDeclared == null || !rawExpected.isAssignableFrom(rawDeclared)) {
            return false;
        }
        if (!expectedType.hasGenerics()) {
            return true;
        }
        ResolvableType[] expectedGenerics = expectedType.getGenerics();
        ResolvableType[] declaredGenerics = declared.as(rawExpected).getGenerics();
        if (declaredGenerics.length == expectedGenerics.length) {
            for (int i = 0; i < expectedGenerics.length; i++) {
                if (declaredGenerics[i].getType() instanceof WildcardType) {
                    return false;
                }
                Class<?> expectedGeneric = expectedGenerics[i].resolve();
                Class<?> declaredGeneric = declaredGenerics[i].resolve();
                if (expectedGeneric != null && declaredGeneric != null && !expectedGeneric.equals(declaredGeneric)) {
                    return false;
                }
            }
        }
        return expectedType.isAssignableFrom(declared);
    }

    private static BeanDefinition findBeanDefinition(ListableBeanFactory beanFactory, String beanName) {
        BeanFactory current = beanFactory;
        while (current instanceof ConfigurableListableBeanFactory) {
            ConfigurableListableBeanFactory configurable = (ConfigurableListableBeanFactory) current;
            if (configurable.containsBeanDefinition(beanName)) {
                return configurable.getMergedBeanDefinition(beanName);
            }
            current = configurable.getParentBeanFactory();
        }
        return null;
    }

    private static ResolvableType resolveRawType(String beanTypeName) {
        if (beanTypeName == null || !ClassUtils.isPresent(beanTypeName, VeloRedisTemplateResolver.class.getClassLoader())) {
            return ResolvableType.NONE;
        }
        return ResolvableType.forClass(ClassUtils.resolveClassName(
                beanTypeName, VeloRedisTemplateResolver.class.getClassLoader()));
    }
}
