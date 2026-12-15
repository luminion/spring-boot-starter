package io.github.luminion.velo.xss;

import io.github.luminion.velo.core.VeloCoreAutoConfiguration;
import io.github.luminion.velo.xss.cleaner.JsoupXssCleaner;
import io.github.luminion.velo.xss.cleaner.SpringHtmlEscapeXssCleaner;
import io.github.luminion.velo.xss.converter.XssStringConverter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.web.util.HtmlUtils;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证 XSS 自动配置在不同策略和 Web 开关下的 Bean 注册行为。 */
class VeloXssAutoConfigurationTests {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    VeloCoreAutoConfiguration.class,
                    VeloXssAutoConfiguration.class
            ));

    @Test
    void shouldNotCreateBuiltInXssBeansForDefaultNoneStrategy() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(XssCleaner.class);
            assertThat(context).doesNotHaveBean(XssStringConverter.class);
        });
    }

    @Test
    void shouldCreateCleanerAndStringConverterForSelectedStrategy() {
        contextRunner
                .withPropertyValues(
                        "velo.xss.strategy=RELAXED"
                )
                .run(context -> {
                    assertThat(context.getBean(XssCleaner.class)).isInstanceOf(JsoupXssCleaner.class);
                    assertThat(context).hasSingleBean(XssStringConverter.class);
                });
    }

    @Test
    void shouldKeepXssIndependentFromWebAutoConfiguration() {
        contextRunner
                .withPropertyValues(
                        "velo.web.enabled=false",
                        "velo.xss.strategy=RELAXED"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(XssCleaner.class);
                    assertThat(context).hasSingleBean(XssStringConverter.class);
                });
    }

    @Test
    void shouldSkipWebConverterWhenWebTargetIsDisabled() {
        contextRunner
                .withPropertyValues(
                        "velo.xss.strategy=RELAXED",
                        "velo.xss.web-enabled=false"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(XssCleaner.class);
                    assertThat(context).doesNotHaveBean(XssStringConverter.class);
                });
    }

    @Test
    void shouldUseSpringEscapeCleanerWithoutJsoup() {
        contextRunner
                .withClassLoader(new FilteredClassLoader("org.jsoup"))
                .withPropertyValues(
                        "velo.xss.strategy=ESCAPE"
                )
                .run(context -> {
                    assertThat(context.getBean(XssCleaner.class)).isInstanceOf(SpringHtmlEscapeXssCleaner.class);
                    assertThat(context.getBean(XssCleaner.class).clean("<b>ok</b>")).isEqualTo("&lt;b&gt;ok&lt;/b&gt;");
                    assertThat(context).hasSingleBean(XssStringConverter.class);
                });
    }

    @Test
    void shouldNotSilentlyRegisterFallbackForJsoupStrategy() {
        contextRunner
                .withClassLoader(new FilteredClassLoader("org.jsoup"))
                .withPropertyValues("velo.xss.strategy=RELAXED")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(XssCleaner.class);
                    assertThat(context).doesNotHaveBean(XssStringConverter.class);
                });
    }

    @Test
    void shouldFailAtStartupForEscapeWithoutHtmlUtilsUnlessCustomCleanerProvided() {
        ApplicationContextRunner nonWeb = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VeloCoreAutoConfiguration.class, VeloXssAutoConfiguration.class));
        nonWeb.withClassLoader(new FilteredClassLoader(HtmlUtils.class))
                .withPropertyValues("velo.xss.strategy=ESCAPE")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("HtmlUtils"));
        nonWeb.withClassLoader(new FilteredClassLoader(HtmlUtils.class.getName(), "org.jsoup"))
                .withPropertyValues("velo.xss.strategy=ESCAPE")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("HtmlUtils"));
        nonWeb.withClassLoader(new FilteredClassLoader(HtmlUtils.class))
                .withPropertyValues("velo.xss.strategy=ESCAPE")
                .withBean(XssCleaner.class, () -> value -> value)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(XssCleaner.class));
        nonWeb.withClassLoader(new FilteredClassLoader(HtmlUtils.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(XssCleaner.class));
        nonWeb.withClassLoader(new FilteredClassLoader(HtmlUtils.class))
                .withPropertyValues("velo.xss.strategy=RELAXED")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(XssCleaner.class));
    }
}
