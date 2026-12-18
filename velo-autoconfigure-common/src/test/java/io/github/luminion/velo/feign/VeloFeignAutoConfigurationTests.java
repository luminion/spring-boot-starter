package io.github.luminion.velo.feign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import feign.Client;
import feign.Request;
import feign.RequestTemplate;
import feign.Response;
import io.github.luminion.velo.VeloProperties;
import io.github.luminion.velo.core.VeloCoreAutoConfiguration;
import io.github.luminion.velo.log.annotation.CostLog;
import io.github.luminion.velo.log.annotation.RequestHeadersLog;
import io.github.luminion.velo.log.annotation.ResponseHeadersLog;
import io.github.luminion.velo.log.annotation.composed.InvokeLog;
import io.github.luminion.velo.log.config.VeloLogAutoConfiguration;
import io.github.luminion.velo.log.core.InvocationLogEngine;
import io.github.luminion.velo.log.model.InvocationLogFeature;
import io.github.luminion.velo.log.model.InvocationLogRecord;
import io.github.luminion.velo.log.model.InvocationLogSource;
import io.github.luminion.velo.log.model.LogPolicyLevel;
import io.github.luminion.velo.trace.TraceContext;
import io.github.luminion.velo.trace.TraceData;
import io.github.luminion.velo.trace.TraceScopeManager;
import io.github.luminion.velo.trace.VeloTraceAutoConfiguration;
import io.github.luminion.velo.trace.W3cTraceContextResolver;
import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 验证 Feign 日志适配器、共享引擎及链路传播配置。
 */
class VeloFeignAutoConfigurationTests {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  VeloCoreAutoConfiguration.class,
                  VeloTraceAutoConfiguration.class,
                  VeloLogAutoConfiguration.class,
                  VeloFeignAutoConfiguration.class,
                  VeloFeignTraceAutoConfiguration.class));

  @AfterEach
  void cleanup() {
    MDC.clear();
  }

  @Test
  void createsSharedEngineAndFeignAdapters() {
    runner.run(
        c -> {
          assertThat(c)
              .hasSingleBean(InvocationLogEngine.class)
              .hasSingleBean(FeignLogAspect.class)
              .hasSingleBean(FeignTraceRequestInterceptor.class)
              .hasSingleBean(FeignInvocationCapability.class);
        });
  }

  @Test
  void removedFeignSwitchDoesNotDisableLoggingOrTracing() {
    runner
        .withPropertyValues("velo.feign.enabled=false")
        .run(
            context ->
                assertThat(context)
                    .hasSingleBean(FeignLogAspect.class)
                    .hasSingleBean(FeignInvocationCapability.class)
                    .hasSingleBean(FeignTraceRequestInterceptor.class));
  }

  @Test
  void tracingDisabledKeepsFeignLogging() {
    runner
        .withPropertyValues("velo.trace.enabled=false")
        .run(
            context ->
                assertThat(context)
                    .hasSingleBean(FeignLogAspect.class)
                    .hasSingleBean(FeignInvocationCapability.class)
                    .doesNotHaveBean(FeignTraceRequestInterceptor.class));
  }

  @Test
  void skipsFeignAdaptersWhenBothLoggingAndTracingAreDisabled() {
    runner
        .withPropertyValues("velo.log.sources.feign.enabled=false", "velo.trace.enabled=false")
        .run(
            context ->
                assertThat(context)
                    .doesNotHaveBean(FeignLogAspect.class)
                    .doesNotHaveBean("feignLogAdvisor")
                    .doesNotHaveBean(FeignInvocationCapability.class)
                    .doesNotHaveBean(FeignTraceRequestInterceptor.class));
  }

  @Test
  void sourceSwitchKeepsTracePropagation() {
    runner
        .withPropertyValues("velo.log.sources.feign.enabled=false")
        .run(
            c -> {
              assertThat(c)
                  .hasSingleBean(FeignLogAspect.class)
                  .doesNotHaveBean(FeignInvocationCapability.class);
              assertThat(c).hasSingleBean(FeignTraceRequestInterceptor.class);
            });
  }

  @Test
  void disablesAllLogBeans() {
    runner
        .withPropertyValues("velo.log.enabled=false")
        .run(
            c -> {
              assertThat(c)
                  .hasSingleBean(FeignLogAspect.class)
                  .hasSingleBean(FeignTraceRequestInterceptor.class)
                  .doesNotHaveBean(InvocationLogEngine.class);
            });
  }

  @Test
  void missingFeignSkipsAdapters() {
    runner
        .withClassLoader(new FilteredClassLoader("org.springframework.cloud.openfeign"))
        .run(c -> assertThat(c).doesNotHaveBean(FeignLogAspect.class));
  }

  @Test
  void invocationCreatesTraceAndPropagatesWithoutDuplicateHeaders() throws Throwable {
    VeloProperties p = new VeloProperties();
    List<InvocationLogRecord> records = new ArrayList<>();
    List<String> traces = new ArrayList<>();
    FeignLogAspect aspect =
        new FeignLogAspect(
            new InvocationLogEngine(
                p,
                String::valueOf,
                record -> {
                  records.add(record);
                  traces.add(MDC.get("traceId"));
                }),
            new TraceScopeManager(p.getLog().getTrace(), new W3cTraceContextResolver()));
    MethodInvocation point = point();
    RequestTemplate template = new RequestTemplate();
    template.header("traceparent", "stale");
    template.header("tracestate", "vendor=stale");
    when(point.proceed())
        .thenAnswer(
            call -> {
              new FeignTraceRequestInterceptor(p).apply(template);
              return "done";
            });
    assertThat(aspect.invoke(point)).isEqualTo("done");
    assertThat(records).hasSize(3);
    assertThat(records.get(2).getFeature()).isEqualTo(InvocationLogFeature.COST_LOG);
    assertThat(records.get(2).getLevel()).isEqualTo(LogPolicyLevel.DEBUG);
    assertThat(records).allSatisfy(record -> assertThat(record.getSource()).isEqualTo(InvocationLogSource.FEIGN));
    assertThat(records.get(2).getContent()).matches("\\d+ms");
    InvocationLogRecord entry = records.get(0);
    assertThat(entry.getFeature()).isEqualTo(InvocationLogFeature.ENTRY_ARGS);
    assertThat(entry.getTarget()).isEqualTo("find()");
    assertThat(entry.getContextContent()).isEqualTo("GET /users/{id}");
    assertThat(entry.getContent()).contains("id=1");
    assertThat(traces.get(0)).matches("[0-9a-f]{32}");
    assertThat(template.headers().get("traceparent"))
        .hasSize(1)
        .allMatch(value -> value.startsWith("00-" + traces.get(0) + "-"));
    assertThat(template.headers()).doesNotContainKey("tracestate");
    assertThat(MDC.get("traceId")).isNull();
    assertThat(FeignInvocationContext.current()).isNull();
    records.clear();
    p.getLog().getSources().getFeign().setEnabled(false);
    assertThat(aspect.invoke(point)).isEqualTo("done");
    assertThat(records).isEmpty();
  }

  @Test
  void logsClientPathFromProxyEvenWhenMethodIsInherited() throws Throwable {
    List<InvocationLogRecord> records = new ArrayList<>();
    MockEnvironment environment = new MockEnvironment().withProperty("api.prefix", "inner/users/");
    FeignLogAspect aspect =
        new FeignLogAspect(
            new InvocationLogEngine(new VeloProperties(), String::valueOf, records::add),
            null, environment);
    Object proxy = Proxy.newProxyInstance(
        getClass().getClassLoader(), new Class<?>[] {PrefixedClient.class},
        (instance, method, args) -> "ok");
    MethodInvocation point = point();
    when(point.getMethod()).thenReturn(UserApi.class.getMethod("find", Long.class));
    when(point.getThis()).thenReturn(proxy);
    when(point.proceed()).thenReturn("ok");

    assertThat(aspect.invoke(point)).isEqualTo("ok");
    assertThat(records).extracting(InvocationLogRecord::getContextContent)
        .containsOnly("GET /inner/users/{id}");
  }

  @Test
  void failedRetryDoesNotLogPreviousResponseHeaders() throws Throwable {
    VeloProperties properties = new VeloProperties();
    properties.getLog().getSources().getFeign().setDefaultAnnotation(HeadersPreset.class);
    List<InvocationLogRecord> records = new ArrayList<>();
    FeignLogAspect aspect =
        new FeignLogAspect(new InvocationLogEngine(properties, String::valueOf, records::add));
    Request first = request("first");
    Request retry = request("retry");
    Response unavailable = Response.builder()
        .request(first)
        .status(503)
        .headers(Collections.singletonMap("X-Response", Collections.singletonList("stale")))
        .build();
    Request.Options options = new Request.Options();
    Client delegate = mock(Client.class);
    when(delegate.execute(first, options)).thenReturn(unavailable);
    when(delegate.execute(retry, options)).thenThrow(new IOException("timeout"));
    Client client = new FeignInvocationCapability().enrich(delegate);
    MethodInvocation point = point();
    when(point.proceed()).thenAnswer(call -> {
      client.execute(first, options);
      FeignInvocationContext context = FeignInvocationContext.current();
      assertThat(context.getResponseHeaders()).isNotEmpty();
      return client.execute(retry, options);
    });

    assertThatThrownBy(() -> aspect.invoke(point)).isInstanceOf(IOException.class).hasMessage("timeout");
    assertThat(records).extracting(InvocationLogRecord::getFeature)
        .contains(InvocationLogFeature.ERROR_LOG, InvocationLogFeature.REQUEST_HEADERS)
        .doesNotContain(InvocationLogFeature.RESPONSE_HEADERS);
    assertThat(records).filteredOn(record -> record.getFeature() == InvocationLogFeature.REQUEST_HEADERS)
        .allSatisfy(record -> assertThat(record.getContent()).contains("retry").doesNotContain("first"));
    assertThat(FeignInvocationContext.current()).isNull();
  }

  private Request request(String attempt) {
    return Request.create(Request.HttpMethod.GET, "http://users/1",
        Collections.singletonMap("X-Attempt", Collections.singletonList(attempt)),
        null, null, new RequestTemplate());
  }

  @Test
  void headersAreSeparateRecordsAndContextIsRestored() throws Throwable {
    VeloProperties p = new VeloProperties();
    p.getLog().getSources().getFeign().setDefaultAnnotation(HeadersPreset.class);
    List<InvocationLogRecord> records = new ArrayList<>();
    FeignLogAspect aspect =
        new FeignLogAspect(
            new InvocationLogEngine(p, String::valueOf, records::add),
            new TraceScopeManager(p.getLog().getTrace(), new W3cTraceContextResolver()));
    FeignInvocationContext outer = FeignInvocationContext.open();
    try {
      MethodInvocation point = point();
      when(point.proceed())
          .thenAnswer(
              call -> {
                FeignInvocationContext current = FeignInvocationContext.current();
                current.captureRequestHeaders(
                    Collections.singletonMap(
                        "X-Request", Collections.singletonList("yes")));
                current.captureResponseHeaders(
                    Collections.singletonMap(
                        "X-Response", Collections.singletonList("ok")));
                throw new IllegalStateException("network");
              });
      assertThatThrownBy(() -> aspect.invoke(point))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("network");
      assertThat(records)
          .extracting(InvocationLogRecord::getFeature)
          .containsExactly(
              InvocationLogFeature.ENTRY_ARGS,
              InvocationLogFeature.REQUEST_HEADERS,
              InvocationLogFeature.ERROR_LOG,
              InvocationLogFeature.RESPONSE_HEADERS,
              InvocationLogFeature.COST_LOG);
      assertThat(records.get(1).getContent()).contains("X-Request", "yes");
      assertThat(records.get(3).getContent()).contains("X-Response", "ok");
      assertThat(records)
          .extracting(InvocationLogRecord::getTarget)
          .containsOnly("find()");
      assertThat(FeignInvocationContext.current()).isSameAs(outer);
    } finally {
      FeignInvocationContext.close();
    }
  }

  @Test
  void interceptorReusesFullContextIncludingSamplingAndState() {
    String id = "4bf92f3577b34da6a3ce929d0e0e4736";
    String parent = "00-" + id + "-00f067aa0ba902b7-01";
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("traceparent", parent);
    headers.put("tracestate", "vendor=preserved");
    TraceData data = new TraceData(id, headers);
    RequestTemplate template = new RequestTemplate();
    template.header("Traceparent", "stale");
    template.header("tracestate", "old=state");
    try (TraceContext.Scope scope = TraceContext.install("traceId", data, true)) {
      new FeignTraceRequestInterceptor(new VeloProperties()).apply(template);
      assertThat(TraceContext.current()).isSameAs(data);
    }
    assertThat(template.headers().get("traceparent")).containsExactly(parent);
    assertThat(template.headers().get("tracestate")).containsExactly("vendor=preserved");
    assertThat(TraceContext.current()).isNull();
    assertThat(MDC.get("traceId")).isNull();
  }

  @Test
  void interceptorWithoutScopeOnlyCreatesOutgoingTrace() {
    RequestTemplate template = new RequestTemplate();
    new FeignTraceRequestInterceptor(new VeloProperties()).apply(template);
    assertThat(template.headers().get("traceparent"))
        .hasSize(1)
        .allMatch(value -> value.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-00"));
    assertThat(MDC.get("traceId")).isNull();
  }

  @Test
  void loggingDisabledFeignAdapterKeepsTraceForWholeCall() {
    runner
        .withPropertyValues("velo.log.enabled=false")
        .run(
            context -> {
              try {
                MethodInvocation point = point();
                RequestTemplate template = new RequestTemplate();
                List<String> seen = new ArrayList<>();
                when(point.proceed())
                    .thenAnswer(
                        call -> {
                          seen.add(MDC.get("traceId"));
                          context.getBean(FeignTraceRequestInterceptor.class).apply(template);
                          assertThat(MDC.get("traceId")).isEqualTo(seen.get(0));
                          return "done";
                        });
                assertThat(context.getBean(FeignLogAspect.class).invoke(point))
                    .isEqualTo("done");
                assertThat(seen.get(0)).matches("[0-9a-f]{32}");
                assertThat(template.headers().get("traceparent"))
                    .allMatch(value -> value.startsWith("00-" + seen.get(0) + "-"));
                assertThat(MDC.get("traceId")).isNull();
              } catch (Throwable error) {
                throw new AssertionError(error);
              }
            });
  }

  @Test
  void propagationSwitchDisablesInterceptorWithoutDisablingLogs() {
    runner
        .withPropertyValues("velo.trace.feign-propagation-enabled=false")
        .run(
            context ->
                assertThat(context)
                    .doesNotHaveBean(FeignTraceRequestInterceptor.class)
                    .hasSingleBean(InvocationLogEngine.class));
  }

  private MethodInvocation point() throws Exception {
    MethodInvocation point = mock(MethodInvocation.class);
    when(point.getMethod()).thenReturn(DemoClient.class.getMethod("find", Long.class));
    when(point.getArguments()).thenReturn(new Object[] {1L});
    return point;
  }

  @FeignClient(name = "users", path = "${api.prefix}")
  interface PrefixedClient extends UserApi {
  }

  interface UserApi {
    @GetMapping("/{id}")
    String find(@PathVariable("id") Long id);
  }

  @Test
  void nullHeaderCollectionAndCaptureFailuresAreIsolatedWithoutStaleRetryData() throws Exception {
    FeignInvocationContext context = FeignInvocationContext.open();
    try {
      Map<String, List<String>> withNull = new LinkedHashMap<>();
      withNull.put("X-Null", null);
      context.captureRequestHeaders(withNull);
      assertThat(context.getRequestHeaders()).containsEntry("X-Null", Collections.emptyList());

      Request first = request("first");
      Map<String, Collection<String>> throwingHeaders = new java.util.AbstractMap<String, Collection<String>>() {
        @Override
        public java.util.Set<Entry<String, Collection<String>>> entrySet() {
          throw new IllegalStateException("bad headers");
        }

        @Override
        public void forEach(java.util.function.BiConsumer<? super String, ? super Collection<String>> action) {
          throw new IllegalStateException("bad headers");
        }
      };
      Request failingHeaders = Request.create(Request.HttpMethod.GET, "http://users/1",
          throwingHeaders, null, null, new RequestTemplate());
      Response okResponse = Response.builder().status(503).request(first)
          .headers(Collections.singletonMap("X-Resp", Collections.singletonList("old"))).build();

      Client delegate = (req, opts) -> {
        if (req == failingHeaders) {
          assertThat(context.getRequestHeaders()).isNull();
          assertThat(context.getResponseHeaders()).isNull();
        }
        return okResponse;
      };
      Client enriched = new FeignInvocationCapability().enrich(delegate);

      assertThat(enriched.execute(first, new Request.Options())).isSameAs(okResponse);
      assertThat(context.getRequestHeaders()).containsKey("X-Attempt");
      assertThat(context.getResponseHeaders()).containsKey("x-resp");

      // 重试时请求头采集失败：先清空旧请求头和旧响应头，且不中断后续 execute 与本次响应头采集。
      assertThat(enriched.execute(failingHeaders, new Request.Options())).isSameAs(okResponse);
      assertThat(context.getRequestHeaders()).isNull();
      assertThat(context.getResponseHeaders()).containsKey("x-resp");

      // 响应头采集失败时不残留旧响应头；client.execute 异常原样传播。
      assertThatThrownBy(() -> context.captureResponseHeaders(throwingHeaders))
          .isInstanceOf(IllegalStateException.class);
      assertThat(context.getResponseHeaders()).isNull();
      Client failingDelegate = (req, opts) -> {
        throw new IOException("connect reset");
      };
      Client failingClient = new FeignInvocationCapability().enrich(failingDelegate);
      assertThatThrownBy(() -> failingClient.execute(first, new Request.Options()))
          .isInstanceOf(IOException.class).hasMessage("connect reset");
    } finally {
      FeignInvocationContext.close();
    }
  }

  @Test
  void resolvesPlaceholdersInMethodMappingWhileKeepingPathVariables() throws Throwable {
    VeloProperties p = new VeloProperties();
    List<InvocationLogRecord> records = new ArrayList<>();
    MockEnvironment env = new MockEnvironment()
        .withProperty("api.prefix", "/api")
        .withProperty("probe.method", "/items/{id}");
    FeignLogAspect aspect = new FeignLogAspect(
        new InvocationLogEngine(p, String::valueOf, records::add), null, env);
    Object proxy = Proxy.newProxyInstance(getClass().getClassLoader(),
        new Class<?>[] {PlaceholderMethodClient.class}, (o, m, a) -> "ok");
    MethodInvocation point = mock(MethodInvocation.class);
    when(point.getThis()).thenReturn(proxy);
    when(point.getMethod()).thenReturn(PlaceholderMethodClient.class.getMethod("item", Long.class));
    when(point.getArguments()).thenReturn(new Object[] {42L});
    when(point.proceed()).thenReturn("ok");

    assertThat(aspect.invoke(point)).isEqualTo("ok");
    assertThat(records).isNotEmpty().allSatisfy(record -> {
      assertThat(record.getContext().getHttpMethod()).isEqualTo("GET");
      assertThat(record.getContext().getPath()).isEqualTo("/api/items/{id}");
    });
  }

  @Test
  void preservesTrailingSlashOnMethodMappingWhileTrimmingClientPrefix() throws Exception {
    assertThat(FeignClientMetadataResolver.resolveRequestMetadata(
        TrailingSlashClient.class.getMethod("items"), "/api", value -> value).getPath())
        .isEqualTo("/api/items/");
    assertThat(FeignClientMetadataResolver.resolveRequestMetadata(
        TrailingSlashClient.class.getMethod("root"), "/api/", value -> value).getPath())
        .isEqualTo("/api/");
    assertThat(FeignClientMetadataResolver.resolveRequestMetadata(
        TrailingSlashClient.class.getMethod("empty"), "/api/", value -> value).getPath())
        .isEqualTo("/api");
    assertThat(FeignClientMetadataResolver.resolveRequestMetadata(
        TrailingSlashClient.class.getMethod("root"), "", value -> value).getPath())
        .isEqualTo("/");
  }

  interface TrailingSlashClient {
    @GetMapping("/items/")
    String items();

    @GetMapping("/")
    String root();

    @GetMapping("")
    String empty();
  }

  @FeignClient(name = "items", path = "${api.prefix}")
  interface PlaceholderMethodClient {
    @GetMapping("${probe.method}")
    String item(@PathVariable("id") Long id);
  }

  @FeignClient(name = "demo-client")
  @RequestMapping("/users")
  interface DemoClient {
    @GetMapping("/{id}")
    @CostLog(level = LogPolicyLevel.DEBUG)
    String find(@PathVariable("id") Long id);
  }
  @Retention(RetentionPolicy.RUNTIME)
  @InvokeLog
  @RequestHeadersLog
  @ResponseHeadersLog
  @interface HeadersPreset {
  }
}
