package io.github.luminion.velo.feign;

import feign.Capability;
import feign.Client;
import feign.Request;
import feign.Response;

import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 为一次 Feign 调用保留最后一次请求尝试的请求头和响应头。
 */
public class FeignInvocationCapability implements Capability {
    private static final Logger LOGGER = LoggerFactory.getLogger(FeignInvocationCapability.class);

    @Override
    public Client enrich(Client client) {
        return new Client() {
            @Override
            public Response execute(Request request, Request.Options options) throws IOException {
                FeignInvocationContext context = FeignInvocationContext.current();
                if (context != null) {
                    context.beginAttempt();
                    try {
                        context.captureRequestHeaders(request == null ? null : request.headers());
                    } catch (RuntimeException ex) {
                        LOGGER.warn("Failed to capture Feign request headers: {}", ex.getClass().getName());
                        LOGGER.debug("Failed to capture Feign request headers", ex);
                    }
                }
                Response response = client.execute(request, options);
                if (context != null && response != null) {
                    try {
                        context.captureResponseHeaders(response.headers());
                    } catch (RuntimeException ex) {
                        LOGGER.warn("Failed to capture Feign response headers: {}", ex.getClass().getName());
                        LOGGER.debug("Failed to capture Feign response headers", ex);
                    }
                }
                return response;
            }
        };
    }
}
