package io.github.luminion.velo.log.support;

import io.github.luminion.velo.log.model.InvocationLogEvent;
import io.github.luminion.velo.log.model.InvocationLogRecord;
import io.github.luminion.velo.log.model.InvocationLogSource;
import io.github.luminion.velo.log.model.LogInvocation;
import io.github.luminion.velo.log.spi.InvocationLogWriter;
import io.github.luminion.velo.log.spi.LogValueFormatter;
import io.github.luminion.velo.util.InvocationUtils;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.aopalliance.intercept.MethodInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.util.ReflectionUtils;

/**
 * 调用适配、对象载荷和安全日志工具。
 * <p>
 * 载荷遵循业务 formatter 的序列化规则，有意不按 password、token 等名称识别或过滤隐私，
 * 默认完整输出且不做字符截断。业务通过字段忽略、自定义 formatter 或关闭载荷日志控制输出。
 * 本类的技术对象、循环引用处理及写入异常隔离不代表提供隐私过滤。
 */
public final class InvocationLogSupport {
    private static final Logger LOGGER = LoggerFactory.getLogger(InvocationLogSupport.class);
    public static final String SERIALIZATION_FAILED_PAYLOAD = "serialization-failed";
    public static final String VOID_RESULT = "void";

    private InvocationLogSupport() {
    }

    /**
     * 按 AOP 调用构造日志调用描述；参数取调用开始时的副本，后续拦截器替换参数不影响日志。
     *
     * @param invocation AOP 方法调用
     * @param source     日志来源
     * @param target     日志中展示的调用目标
     * @return 日志调用描述
     */
    public static LogInvocation invocation(MethodInvocation invocation, InvocationLogSource source, String target) {
        Method method = invocation.getMethod();
        Object targetObject = invocation.getThis();
        Class<?> type = targetObject == null ? method.getDeclaringClass() : AopUtils.getTargetClass(targetObject);
        Object[] arguments = invocation.getArguments();
        return LogInvocation.builder()
                .method(method)
                .targetClass(type)
                .source(source)
                .target(target)
                .arguments(arguments == null ? new Object[0] : arguments.clone())
                .build();
    }

    public static Map<String, Object> arguments(String[] names, Object[] args) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                values.put(i < names.length ? names[i] : "arg" + i, args[i]);
            }
        }
        return values;
    }

    /**
     * 在当前调用阶段格式化入参，入口与退出参数共用同一载荷规则。
     */
    public static String formatArguments(InvocationLogEvent event, LogValueFormatter formatter) {
        Object[] args = event.getInvocation().getArguments();
        Map<String, Object> values = arguments(event.getParameterNames(), args);
        return format(values, formatter);
    }

    public static String format(Object value, LogValueFormatter formatter) {
        try {
            Object safeValue = sanitize(value, new IdentityHashMap<>(), 0);
            return singleLine(formatter.format(safeValue));
        } catch (RuntimeException error) {
            // 不用 toString 回退，避免绕过 Jackson 的字段忽略规则。
            return SERIALIZATION_FAILED_PAYLOAD;
        }
    }

    /**
     * HTTP 返回包装只记录 body，保持 Jackson 字段规则，不序列化包装中的技术状态。
     */
    public static String formatResult(Object value, LogValueFormatter formatter) {
        try {
            if (value != null) {
                for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
                    // 使用名称识别，保持非 Web 应用不依赖 Spring HTTP 类型。
                    if ("org.springframework.http.HttpEntity".equals(type.getName())) {
                        value =
                                ReflectionUtils.invokeMethod(ReflectionUtils.findMethod(type, "getBody"), value);
                        break;
                    }
                }
            }
            return format(value, formatter);
        } catch (RuntimeException error) {
            return SERIALIZATION_FAILED_PAYLOAD;
        }
    }

    public static boolean enabled(InvocationLogWriter writer, InvocationLogRecord record) {
        try {
            return writer.isEnabled(record);
        } catch (RuntimeException error) {
            return false;
        }
    }

    public static void safeWrite(InvocationLogWriter writer, InvocationLogRecord record) {
        try {
            writer.write(record);
        } catch (RuntimeException error) {
            LOGGER.warn("Invocation log writer failed for {}: {}",
                    singleLine(record.getTarget()), exceptionSummary(error));
            LOGGER.debug("Invocation log writer failed for {}", singleLine(record.getTarget()), error);
        }
    }

    /**
     * 仅返回异常类名（及直接 cause 类名），避免将可能包含敏感请求数据的异常消息写入 WARN 日志。
     */
    public static String exceptionSummary(Throwable error) {
        if (error == null) {
            return "unknown";
        }
        Throwable cause = error.getCause();
        if (cause == null || cause == error) {
            return error.getClass().getName();
        }
        return error.getClass().getName() + " (caused by " + cause.getClass().getName() + ")";
    }

    /**
     * 保留 DTO，避免改写 Jackson 字段语义；流、Servlet 等技术对象不读取内容。
     */
    private static Object sanitize(Object value, IdentityHashMap<Object, Boolean> visited, int depth) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[]) {
            return "<byte[" + ((byte[]) value).length + "]>";
        }
        if (depth > 32) {
            return "[omitted]";
        }
        if (visited.containsKey(value)) {
            return "[circular]";
        }
        if (value instanceof Map<?, ?>
                || value instanceof Collection<?>
                || value.getClass().isArray()) {
            visited.put(value, Boolean.TRUE);
            try {
                if (value instanceof Map<?, ?>) {
                    Map<Object, Object> result = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                        result.put(entry.getKey(), sanitize(entry.getValue(), visited, depth + 1));
                    }
                    return result;
                }
                Collection<Object> result = new ArrayList<>();
                if (value instanceof Collection<?>) {
                    for (Object item : (Collection<?>) value) {
                        result.add(sanitize(item, visited, depth + 1));
                    }
                } else {
                    for (int i = 0; i < Array.getLength(value); i++) {
                        result.add(sanitize(Array.get(value, i), visited, depth + 1));
                    }
                }
                return result;
            } finally {
                visited.remove(value);
            }
        }
        return InvocationUtils.isLoggableValue(value) ? value : "[omitted]";
    }

    public static String singleLine(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\n') {
                result.append("\\n");
            } else if (c == '\r') {
                result.append("\\r");
            } else if (c == '\t') {
                result.append("\\t");
            } else if (c < 0x20 || c == '\u2028' || c == '\u2029') {
                result.append(String.format("\\u%04x", (int) c));
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    public static String quote(String value) {
        String escaped =
                singleLine(value == null ? null : value.replace("\\", "\\\\").replace("\"", "\\\""));
        return "\"" + escaped + "\"";
    }

    public static boolean exceedsSlowThresholdNanos(long elapsedNanos, long threshold) {
        return elapsedNanos >= TimeUnit.MILLISECONDS.toNanos(threshold);
    }
}
