package io.github.luminion.velo.xss;

import io.github.luminion.velo.VeloProperties;
import io.github.luminion.velo.xss.cleaner.JsoupXssCleaner;
import io.github.luminion.velo.xss.cleaner.SpringHtmlEscapeXssCleaner;
import io.github.luminion.velo.xss.converter.XssStringConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ClassUtils;

/**
 * XSS 自动配置。
 *
 * <p>XSS 与 Web 总开关解耦：清洗器可以供 Jackson 等非 Web 适配器使用，Web
 * 字符串转换器由 {@code velo.xss.web-enabled} 单独控制。</p>
 */
@AutoConfiguration
public class VeloXssAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(VeloXssAutoConfiguration.class);
    private static final String HTML_UTILS_CLASS = "org.springframework.web.util.HtmlUtils";

    private static void requireHtmlUtilsForEscape(XssStrategy strategy, ClassLoader classLoader) {
        if (strategy == XssStrategy.ESCAPE && !ClassUtils.isPresent(HTML_UTILS_CLASS, classLoader)) {
            throw new IllegalStateException("[Velo Starter] XSS strategy ESCAPE requires " + HTML_UTILS_CLASS
                    + " (spring-web). Add spring-web or provide a custom XssCleaner bean.");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.jsoup.Jsoup")
    @Conditional(XssStrategyEnabledCondition.class)
    static class JsoupXssConfiguration {

        /**
         * 使用配置中的清洗策略创建 Jsoup 清洗器。
         *
         * @param properties Starter 配置
         * @return Jsoup XSS 清洗器
         */
        @Bean
        @ConditionalOnMissingBean
        public XssCleaner xssCleaner(VeloProperties properties, ResourceLoader resourceLoader) {
            XssStrategy strategy = properties.getXss().getStrategy();
            // JsoupXssCleaner 在 ESCAPE 策略下同样委托 Spring HtmlUtils.htmlEscape。
            requireHtmlUtilsForEscape(strategy, resourceLoader.getClassLoader());
            return new JsoupXssCleaner(strategy);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass("org.jsoup.Jsoup")
    @Conditional(XssStrategyEnabledCondition.class)
    static class SpringXssConfiguration {

        /**
         * 检查缺少 Jsoup 依赖时所选清洗策略是否需要提示。
         *
         * @param properties Starter 配置
         */
        SpringXssConfiguration(VeloProperties properties) {
            XssStrategy strategy = properties.getXss().getStrategy();
            if (strategy != XssStrategy.NONE && strategy != XssStrategy.ESCAPE) {
                log.warn("[Velo Starter] XSS protection is enabled with strategy {}, but jsoup is not present. " +
                        "No XssCleaner will be registered. Add org.jsoup:jsoup or use strategy=ESCAPE.", strategy);
            }
        }

        /**
         * 创建基于 Spring HTML 转义的清洗器。
         *
         * @return HTML 转义 XSS 清洗器
         */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = "velo.xss", name = "strategy", havingValue = "ESCAPE")
        public XssCleaner xssCleaner(ResourceLoader resourceLoader) {
            requireHtmlUtilsForEscape(XssStrategy.ESCAPE, resourceLoader.getClassLoader());
            return new SpringHtmlEscapeXssCleaner();
        }
    }

    /**
     * 创建 Web MVC 使用的 XSS 字符串转换器。
     *
     * @param xssCleaner 已注册的 XSS 清洗器
     * @return XSS 字符串转换器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(XssCleaner.class)
    @ConditionalOnWebApplication
    @ConditionalOnProperty(prefix = "velo.xss", name = "web-enabled", havingValue = "true",
            matchIfMissing = true)
    public XssStringConverter xssStringConverter(XssCleaner xssCleaner) {
        return new XssStringConverter(xssCleaner);
    }
}
