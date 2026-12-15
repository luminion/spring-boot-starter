package io.github.luminion.velo.feign;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.Getter;

/**
 * Feign 同步调用的实际请求上下文；头信息保留为不可修改的快照。
 */
@Getter
public final class FeignInvocationContext {
    private static final ThreadLocal<Deque<FeignInvocationContext>> CURRENT =
            new ThreadLocal<>();
    /** 当前 Feign 调用捕获的请求头快照。 */
    private Map<String, List<String>> requestHeaders;

    /** 当前 Feign 调用捕获的响应头快照。 */
    private Map<String, List<String>> responseHeaders;

    private FeignInvocationContext() {
    }

    public static FeignInvocationContext open() {
        FeignInvocationContext context = new FeignInvocationContext();
        Deque<FeignInvocationContext> stack = CURRENT.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            CURRENT.set(stack);
        }
        stack.push(context);
        return context;
    }

    /** 只读取已有上下文，无上下文时不在线程上保留空状态。 */
    public static FeignInvocationContext current() {
        Deque<FeignInvocationContext> stack = CURRENT.get();
        if (stack == null || stack.isEmpty()) {
            CURRENT.remove();
            return null;
        }
        return stack.peek();
    }

    public static void close() {
        Deque<FeignInvocationContext> stack = CURRENT.get();
        if (stack == null || stack.isEmpty()) {
            CURRENT.remove();
            return;
        }
        stack.pop();
        if (stack.isEmpty()) {
            CURRENT.remove();
        }
    }

    /**
     * 同一次 Feign 调用可能重试多次，每次发送前同时清除上一次的请求头和响应头，
     * 避免本次采集失败时残留旧快照。
     */
    void beginAttempt() {
        requestHeaders = null;
        responseHeaders = null;
    }

    /**
     * 复制底层请求头，避免调用方后续修改影响日志快照。
     */
    public void captureRequestHeaders(Map<String, ? extends Collection<String>> headers) {
        requestHeaders = null;
        requestHeaders = copy(headers);
    }

    /**
     * 复制底层响应头，避免调用方后续修改影响日志快照。
     */
    public void captureResponseHeaders(Map<String, ? extends Collection<String>> headers) {
        responseHeaders = null;
        responseHeaders = copy(headers);
    }

    private Map<String, List<String>> copy(Map<String, ? extends Collection<String>> headers) {
        Map<String, List<String>> values = new LinkedHashMap<>();
        if (headers != null) {
            headers.forEach((key, value) -> values.put(key,
                    value == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(value))));
        }
        return Collections.unmodifiableMap(values);
    }
}
