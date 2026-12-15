package io.github.luminion.velo.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.luminion.velo.VeloProperties;
import io.github.luminion.velo.core.VeloCoreAutoConfiguration;
import io.github.luminion.velo.log.config.VeloLogAutoConfiguration;
import io.github.luminion.velo.log.core.InvocationLogEngine;
import io.github.luminion.velo.log.model.InvocationLogFeature;
import io.github.luminion.velo.log.model.InvocationLogRecord;
import io.github.luminion.velo.log.spi.LogValueFormatter;
import io.github.luminion.velo.trace.HeaderTraceContextResolver;
import io.github.luminion.velo.trace.VeloTraceAutoConfiguration;
import io.github.luminion.velo.web.exception.VeloValidationWebExceptionHandler;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import java.util.ArrayList;
import java.util.List;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

/** 验证 Web 自动配置开关、过滤器注册和链路上下文生命周期。 */
class VeloWebAutoConfigurationTests {
    private final WebApplicationContextRunner runner =
            new WebApplicationContextRunner()
                    .withConfiguration(
                            AutoConfigurations.of(
                                    VeloCoreAutoConfiguration.class,
                                    VeloTraceAutoConfiguration.class,
                                    VeloLogAutoConfiguration.class,
                                    VeloWebAutoConfiguration.class,
                                    VeloWebTraceAutoConfiguration.class));

    @AfterEach
    void clear() {
        MDC.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void createsSharedEngineAndServletAdapters() {
        runner.run(
                c -> {
                    assertThat(
                            c.getBean("traceIdFilterRegistration", FilterRegistrationBean.class)
                                    .isAsyncSupported())
                            .isTrue();
                    assertThat(c)
                            .hasSingleBean(VeloWebMvcConfigurer.class)
                            .hasSingleBean(ControllerLogAspect.class)
                            .hasSingleBean(TraceIdFilter.class)
                            .hasSingleBean(InvocationLogEngine.class)
                            .hasSingleBean(LogValueFormatter.class);
                });
    }

    @Test
    void controllerLoggingSkipsFinalAdviceButKeepsResponseBodyMethods() {
        runner.withConfiguration(AutoConfigurations.of(AopAutoConfiguration.class))
                .withBean(FinalAdvice.class)
                .withBean(ResponseEndpoint.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(AopUtils.isAopProxy(context.getBean(FinalAdvice.class))).isFalse();
                    assertThat(AopUtils.canApply(ControllerLogAspect.pointcut(), VeloValidationWebExceptionHandler.class))
                            .isFalse();
                    assertThat(AopUtils.isAopProxy(context.getBean(ResponseEndpoint.class))).isTrue();
                });
    }

    @RestControllerAdvice
    static final class FinalAdvice {
        @ExceptionHandler(IllegalArgumentException.class)
        public String handle(IllegalArgumentException cause) {
            return cause.getMessage();
        }
    }

    static class ResponseEndpoint {
        /**
         * 验证仅在方法声明响应体的入口仍能记录日志。
         */
        @ResponseBody
        public String message() {
            return "ok";
        }
    }

    @Test
    void controllerSwitchKeepsTraceFilter() {
        runner
                .withPropertyValues("velo.log.sources.controller.enabled=false")
                .run(
                        c -> {
                            assertThat(c).doesNotHaveBean(ControllerLogAspect.class);
                            assertThat(c).hasSingleBean(TraceIdFilter.class);
                        });
    }

    @Test
    void logSwitchDisablesLogBeans() {
        runner
                .withPropertyValues("velo.log.enabled=false")
                .run(
                        c ->
                                assertThat(c)
                                        .doesNotHaveBean(ControllerLogAspect.class)
                                        .hasSingleBean(TraceIdFilter.class));
    }

    @Test
    void traceSwitchDisablesFilterOnly() {
        runner
                .withPropertyValues("velo.log.trace.enabled=false")
                .run(
                        c -> {
                            assertThat(c).doesNotHaveBean(TraceIdFilter.class);
                            assertThat(c).hasSingleBean(ControllerLogAspect.class);
                        });
    }

    @Test
    void webEnhancementSwitchDoesNotDisableIndependentTraceFilter() {
        runner
                .withPropertyValues("velo.web.enabled=false")
                .run(
                        context ->
                                assertThat(context)
                                        .hasSingleBean(TraceIdFilter.class)
                                        .doesNotHaveBean(ControllerLogAspect.class));
    }

    @Test
    void acceptsIncomingHeaderAndRestoresExistingMdc() throws Exception {
        VeloProperties p = new VeloProperties();
        TraceIdFilter filter = new TraceIdFilter(p, new HeaderTraceContextResolver("X-Trace-Id"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Trace-Id", "incoming");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MDC.put("traceId", "caller");
        MDC.put("user", "alice");
        filter.doFilter(
                request, response, (req, res) -> assertThat(MDC.get("traceId")).isEqualTo("incoming"));
        assertThat(response.getHeader("X-Trace-Id")).isEqualTo("incoming");
        assertThat(MDC.get("traceId")).isEqualTo("caller");
        assertThat(MDC.get("user")).isEqualTo("alice");
    }

    @Test
    void freshRequestsDoNotReuseWorkerTrace() throws Exception {
        TraceIdFilter filter = new TraceIdFilter(new VeloProperties());
        MDC.put("traceId", "worker-leftover");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            filter.doFilter(
                    new MockHttpServletRequest(),
                    new MockHttpServletResponse(),
                    (req, res) -> ids.add(MDC.get("traceId")));
        }
        assertThat(ids).hasSize(2).allMatch(id -> id.matches("[0-9a-f]{32}"));
        assertThat(ids.get(0)).isNotEqualTo(ids.get(1));
        assertThat(MDC.get("traceId")).isEqualTo("worker-leftover");
    }

    @Test
    void rejectsUnsafeHeaderAndCleansUpAfterFailure() {
        TraceIdFilter filter = new TraceIdFilter(new VeloProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("traceparent", "bad trace");
        assertThatThrownBy(
                () ->
                        filter.doFilter(
                                request,
                                new MockHttpServletResponse(),
                                (req, res) -> {
                                    assertThat(MDC.get("traceId")).matches("[0-9a-f]{32}");
                                    throw new ServletException("broken");
                                }))
                .isInstanceOf(ServletException.class)
                .hasMessage("broken");
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void asyncAndErrorDispatchReuseRequestTraceAndRestoreWorker() throws Exception {
        TraceIdFilter filter = new TraceIdFilter(new VeloProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        List<String> ids = new ArrayList<>();
        filter.doFilter(
                request, new MockHttpServletResponse(), (req, res) -> ids.add(MDC.get("traceId")));
        MDC.put("traceId", "dispatch-worker");
        for (DispatcherType type : new DispatcherType[]{DispatcherType.ASYNC, DispatcherType.ERROR}) {
            request.setDispatcherType(type);
            filter.doFilter(
                    request, new MockHttpServletResponse(), (req, res) -> ids.add(MDC.get("traceId")));
            assertThat(MDC.get("traceId")).isEqualTo("dispatch-worker");
        }
        assertThat(ids).hasSize(3).containsOnly(ids.get(0));
    }

    @Test
    void customKeyKeepsOtherMdcAndDoesNotWriteTraceResponseHeader() throws Exception {
        VeloProperties p = new VeloProperties();
        p.getLog().getTrace().setMdcKey("requestId");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "custom");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MDC.put("traceId", "unrelated");
        new TraceIdFilter(p, new HeaderTraceContextResolver("X-Request-Id"))
                .doFilter(
                        request,
                        response,
                        (req, res) -> {
                            assertThat(MDC.get("requestId")).isEqualTo("custom");
                            assertThat(MDC.get("traceId")).isEqualTo("unrelated");
                        });
        assertThat(response.getHeader("X-Request-Id")).isNull();
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void controllerUsesMappingTemplateAndDefaultArgsAndResultRecords() throws Throwable {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/users/1");
        request.setQueryString("secret=hidden");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/users/{id}");
        RequestContextHolder.setRequestAttributes(
                new ServletRequestAttributes(request, new MockHttpServletResponse()));
        List<InvocationLogRecord> records = new ArrayList<>();
        ControllerLogAspect aspect =
                new ControllerLogAspect(
                        new InvocationLogEngine(new VeloProperties(), String::valueOf, records::add));
        MethodInvocation point = mock(MethodInvocation.class);
        when(point.getMethod()).thenReturn(Endpoint.class.getMethod("find", Long.class));
        when(point.getThis()).thenReturn(new Endpoint());
        when(point.getArguments()).thenReturn(new Object[]{1L});
        when(point.proceed()).thenReturn("done");
        assertThat(aspect.invoke(point)).isEqualTo("done");
        assertThat(records).hasSize(3);
        assertThat(records.get(2).getFeature()).isEqualTo(InvocationLogFeature.COST_LOG);
        assertThat(records.get(2).getContent()).matches("\\d+ms");
        assertThat(records.get(0).getFeature()).isEqualTo(InvocationLogFeature.ENTRY_ARGS);
        assertThat(records.get(1).getFeature()).isEqualTo(InvocationLogFeature.EXIT_RESULT);
        assertThat(records.get(1).getTarget()).isEqualTo(records.get(0).getTarget());
        assertThat(records.get(1).getContent()).contains("done");
        assertThat(records.get(0).getTarget()).isEqualTo("find()");
        assertThat(records.get(0).getContextContent()).isEqualTo("127.0.0.1 GET /users/{id}")
                .doesNotContain("secret");
        assertThat(records.get(0).getContent()).contains("id=1");
    }

    static class Endpoint {
        public String find(Long id) {
            return "done";
        }
    }
}
