package io.github.luminion.velo.feign;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.function.UnaryOperator;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Feign 元数据解析器。
 */
final class FeignClientMetadataResolver {

    private static final String FEIGN_CLIENT_ANNOTATION = "org.springframework.cloud.openfeign.FeignClient";

    private FeignClientMetadataResolver() {
    }

    static String resolveClientAttribute(Class<?> type, String attribute) {
        MergedAnnotation<Annotation> annotation = MergedAnnotations.from(type,
                MergedAnnotations.SearchStrategy.TYPE_HIERARCHY).get(FEIGN_CLIENT_ANNOTATION);
        return annotation.isPresent() ? annotation.getString(attribute) : "";
    }

    static FeignRequestMetadata resolveRequestMetadata(Method method, String clientPath,
            UnaryOperator<String> placeholderResolver) {
        UnaryOperator<String> resolver = placeholderResolver == null ? UnaryOperator.identity() : placeholderResolver;
        // 标准 OpenFeign 契约禁止在 @FeignClient 接口上叠加类级 @RequestMapping，此处仅读取声明类。
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(method.getDeclaringClass(), RequestMapping.class);
        RequestMapping methodMapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        String basePath = joinPath(clientPath, resolver.apply(extractFirstPath(classMapping)), true);
        String path = joinPath(basePath, resolver.apply(extractFirstPath(methodMapping)), false);
        String httpMethod = extractHttpMethod(method);
        return new FeignRequestMetadata(httpMethod, path);
    }

    private static String extractHttpMethod(Method method) {
        RequestMapping requestMapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (requestMapping != null && requestMapping.method().length > 0) {
            return requestMapping.method()[0].name();
        }
        return "";
    }

    private static String extractFirstPath(RequestMapping requestMapping) {
        if (requestMapping == null) {
            return "";
        }
        if (requestMapping.path().length > 0) {
            return requestMapping.path()[0];
        }
        if (requestMapping.value().length > 0) {
            return requestMapping.value()[0];
        }
        return "";
    }

    private static String joinPath(String classPath, String methodPath, boolean stripTrailingSlash) {
        if (!StringUtils.hasText(classPath) && !StringUtils.hasText(methodPath)) {
            return "";
        }
        String normalizedClassPath = normalizePath(classPath, true);
        String normalizedMethodPath = normalizePath(methodPath, stripTrailingSlash);
        if (!StringUtils.hasText(normalizedClassPath)) {
            return normalizedMethodPath;
        }
        if (!StringUtils.hasText(normalizedMethodPath)) {
            return normalizedClassPath;
        }
        if ("/".equals(normalizedClassPath)) {
            return normalizedMethodPath;
        }
        if (stripTrailingSlash && "/".equals(normalizedMethodPath)) {
            return normalizedClassPath;
        }
        return normalizedClassPath + normalizedMethodPath;
    }

    private static String normalizePath(String path, boolean stripTrailingSlash) {
        if (!StringUtils.hasText(path)) {
            return "";
        }
        String normalized = path.trim();
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        while (normalized.contains("//")) {
            normalized = normalized.replace("//", "/");
        }
        if (stripTrailingSlash && normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
