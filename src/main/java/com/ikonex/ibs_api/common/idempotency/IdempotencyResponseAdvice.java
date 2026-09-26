package com.ikonex.ibs_api.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * @deprecated Superseded by {@link IdempotencyCacheService#claim}, which binds the
 * key to the canonical request body and claims it atomically before the side
 * effect. No longer registered for any path (see StepUpWebMvcConfigurer); kept only
 * until the file can be removed. Do not register it again: it hashes only
 * key+principal+endpoint, so a reused key with a different body would replay.
 */
@Deprecated(forRemoval = true)
@ControllerAdvice(basePackages = "com.ikonex.ibs_api")
@RequiredArgsConstructor
public class IdempotencyResponseAdvice implements ResponseBodyAdvice<Object> {

    private final IdempotencyCacheService cacheService;
    private final ObjectMapper objectMapper;

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(request instanceof ServletServerHttpRequest servletRequest)) {
            return body;
        }
        HttpServletRequest httpRequest = servletRequest.getServletRequest();
        Object key = httpRequest.getAttribute(IdempotencyInterceptor.KEY_ATTR);
        if (key == null) {
            return body;
        }
        try {
            int status = response instanceof ServletServerHttpResponse servletResponse
                    ? servletResponse.getServletResponse().getStatus()
                    : (body instanceof ResponseEntity<?> entity ? entity.getStatusCode().value() : 200);
            if (status >= 200 && status < 300) {
                cacheService.saveIfAbsent(
                        String.valueOf(key),
                        String.valueOf(httpRequest.getAttribute(IdempotencyInterceptor.PRINCIPAL_ATTR)),
                        String.valueOf(httpRequest.getAttribute(IdempotencyInterceptor.ENDPOINT_ATTR)),
                        String.valueOf(httpRequest.getAttribute(IdempotencyInterceptor.REQUEST_HASH_ATTR)),
                        status,
                        objectMapper.writeValueAsString(body));
            }
        } catch (Exception ignored) {
            // Idempotency cache failure must not roll back a successfully accepted STK initiation.
        }
        return body;
    }
}
