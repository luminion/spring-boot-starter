package io.github.luminion.velo.log.aspect;

import org.springframework.aop.support.DefaultPointcutAdvisor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.luminion.velo.VeloProperties;
import io.github.luminion.velo.log.annotation.CostLog;
import io.github.luminion.velo.log.annotation.ExitArgs;
import io.github.luminion.velo.log.annotation.LogIgnore;
import io.github.luminion.velo.log.annotation.composed.InvokeLog;
import io.github.luminion.velo.log.core.InvocationLogEngine;
import io.github.luminion.velo.log.model.InvocationLogFeature;
import io.github.luminion.velo.log.model.InvocationLogRecord;
import io.github.luminion.velo.log.spi.InvocationLogWriter;
import io.github.luminion.velo.log.spi.LogValueFormatter;
import io.github.luminion.velo.web.ControllerLogAspect;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Pointcut;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 验证调用日志切面对方法结果、异常和参数的记录行为。
 */
class InvokeLogAspectTest {

  @Test
  void shouldCaptureFinishArgsForNormalAndExceptionalCompletion() {
    LogValueFormatter formatter =
        value -> {
          if (!(value instanceof Map)) {
            return String.valueOf(value);
          }
          Object argument = ((Map<?, ?>) value).values().iterator().next();
          String text = argument instanceof MutableArgument
              ? ((MutableArgument) argument).value
              : String.valueOf(value);
          return text;
        };
    CapturingInvocationLogWriter writer = new CapturingInvocationLogWriter();
    InvokeLogAspect aspect =
        new InvokeLogAspect(new InvocationLogEngine(new VeloProperties(), formatter, writer));
    AspectJProxyFactory proxyFactory = new AspectJProxyFactory(new DemoService());
    proxyFactory.setInterfaces(DemoOperations.class);
    proxyFactory.addAdvisor(new DefaultPointcutAdvisor(InvokeLogAspect.pointcut(), aspect));
    DemoOperations proxy = proxyFactory.getProxy();

    MutableArgument successfulArgument = new MutableArgument("before");
    proxy.complete(successfulArgument);

    assertThat(writer.records)
        .extracting(InvocationLogRecord::getFeature)
        .containsExactly(
            InvocationLogFeature.ENTRY_ARGS,
            InvocationLogFeature.EXIT_ARGS,
            InvocationLogFeature.EXIT_RESULT,
            InvocationLogFeature.COST_LOG);
    assertThat(writer.records.get(0).getContent()).isEqualTo("before");
    assertThat(writer.records.get(1).getContent()).isEqualTo("complete");
    assertThat(writer.records.get(2).getContent()).isEqualTo("void");

    MutableArgument failedArgument = new MutableArgument("before");
    assertThatThrownBy(() -> proxy.fail(failedArgument))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("boom");

    assertThat(writer.records).hasSize(8);
    assertThat(writer.records.get(5).getFeature()).isEqualTo(InvocationLogFeature.EXIT_ARGS);
    assertThat(writer.records.get(5).getContent()).isEqualTo("failed");
    assertThat(writer.records.get(6).getContent()).contains(IllegalStateException.class.getName());
    assertThat(writer.records.get(7).getFeature()).isEqualTo(InvocationLogFeature.COST_LOG);

    MutableArgument ignoredArgument = new MutableArgument("secret");
    assertThat(proxy.ignore(ignoredArgument)).isSameAs(ignoredArgument);

    assertThat(writer.records).hasSize(8);
  }

  @Test
  void alignsControllerAdviceAndNonPublicControllerMethodsWithoutOverlap() {
    Pointcut controller = ControllerLogAspect.pointcut();
    Pointcut ordinary = InvokeLogAspect.pointcut();

    assertThat(AopUtils.canApply(controller, LoggedRestAdvice.class)).isFalse();
    assertThat(AopUtils.canApply(ordinary, LoggedRestAdvice.class)).isTrue();
    assertThat(AopUtils.canApply(controller, LoggedMethodAdvice.class)).isFalse();
    assertThat(AopUtils.canApply(ordinary, LoggedMethodAdvice.class)).isTrue();
    assertThat(AopUtils.canApply(controller, PlainFinalAdvice.class)).isFalse();
    assertThat(AopUtils.canApply(ordinary, PlainFinalAdvice.class)).isFalse();
    assertThat(AopUtils.canApply(controller, MixedVisibilityController.class)).isTrue();
    assertThat(AopUtils.canApply(ordinary, MixedVisibilityController.class)).isTrue();

    CapturingInvocationLogWriter writer = new CapturingInvocationLogWriter();
    InvocationLogEngine engine = new InvocationLogEngine(new VeloProperties(), String::valueOf, writer);
    AspectJProxyFactory controllerFactory = new AspectJProxyFactory(new MixedVisibilityController());
    controllerFactory.setProxyTargetClass(true);
    controllerFactory.addAdvisor(new DefaultPointcutAdvisor(controller, new ControllerLogAspect(engine)));
    controllerFactory.addAdvisor(new DefaultPointcutAdvisor(ordinary, new InvokeLogAspect(engine)));
    MixedVisibilityController proxy = controllerFactory.getProxy();

    proxy.publicEndpoint();
    assertThat(writer.records)
        .filteredOn(record -> record.getFeature() == InvocationLogFeature.COST_LOG)
        .hasSize(1);
    assertThat(writer.records)
        .extracting(InvocationLogRecord::getSource)
        .containsOnly(io.github.luminion.velo.log.model.InvocationLogSource.CONTROLLER);
    writer.records.clear();

    proxy.packagePrivateHelper();
    assertThat(writer.records).extracting(InvocationLogRecord::getFeature)
        .containsExactly(InvocationLogFeature.COST_LOG);
    assertThat(writer.records.get(0).getSource())
        .isEqualTo(io.github.luminion.velo.log.model.InvocationLogSource.ANNOTATION);
    writer.records.clear();

    AspectJProxyFactory adviceFactory = new AspectJProxyFactory(new LoggedRestAdvice());
    adviceFactory.setProxyTargetClass(true);
    adviceFactory.addAdvisor(new DefaultPointcutAdvisor(controller, new ControllerLogAspect(engine)));
    adviceFactory.addAdvisor(new DefaultPointcutAdvisor(ordinary, new InvokeLogAspect(engine)));
    ((LoggedRestAdvice) adviceFactory.getProxy()).handle();
    assertThat(writer.records).extracting(InvocationLogRecord::getFeature)
        .containsExactly(InvocationLogFeature.COST_LOG);
    assertThat(writer.records.get(0).getSource())
        .isEqualTo(io.github.luminion.velo.log.model.InvocationLogSource.ANNOTATION);
  }

  @RestControllerAdvice
  static class LoggedRestAdvice {
    @CostLog
    public String handle() { return "err"; }
  }

  @ControllerAdvice
  static class LoggedMethodAdvice {
    @ResponseBody
    @CostLog
    public String handle() { return "err"; }
  }

  @RestControllerAdvice
  static final class PlainFinalAdvice {
    public String handle() { return "err"; }
  }

  @RestController
  static class MixedVisibilityController {
    @CostLog
    public String publicEndpoint() { return "ok"; }

    @CostLog
    String packagePrivateHelper() { return "internal"; }
  }

  interface DemoOperations {

    void complete(MutableArgument argument);

    void fail(MutableArgument argument);

    MutableArgument ignore(MutableArgument argument);
  }

  static class DemoService implements DemoOperations {

    @Override
    @InvokeLog
    @ExitArgs
    public void complete(MutableArgument argument) {
      argument.value = "complete";
    }

    @Override
    @InvokeLog
    @ExitArgs
    public void fail(MutableArgument argument) {
      argument.value = "failed";
      throw new IllegalStateException("boom");
    }

    @Override
    @InvokeLog
    @LogIgnore
    public MutableArgument ignore(MutableArgument argument) {
      return argument;
    }
  }

  static class MutableArgument {

    private String value;

    MutableArgument(String value) {
      this.value = value;
    }
  }

  static class CapturingInvocationLogWriter implements InvocationLogWriter {

    private final List<InvocationLogRecord> records = new ArrayList<>();

    @Override
    public void write(InvocationLogRecord record) {
      records.add(record);
    }
  }
}
