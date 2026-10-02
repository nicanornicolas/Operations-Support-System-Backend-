package com.ikonex.ibs_api.security.jwt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.ikonex.ibs_api.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.LocalDateTime;

public final class JwtAuthResponseWriter {

    // Match Spring Boot's mapper: ISO-8601 strings, not epoch numbers, for dates.
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private JwtAuthResponseWriter() {
    }

    public static void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        write(response, HttpServletResponse.SC_UNAUTHORIZED, message, null);
    }

    public static void writeForbidden(HttpServletResponse response, String message) throws IOException {
        write(response, HttpServletResponse.SC_FORBIDDEN, message, null);
    }

    public static void writeForbidden(HttpServletResponse response, String message, String code) throws IOException {
        write(response, HttpServletResponse.SC_FORBIDDEN, message, code);
    }

    private static void write(HttpServletResponse response, int status, String message, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        java.util.Map<String, String> data = code == null ? null : java.util.Map.of(
                "code", code,
                "requestId", com.ikonex.ibs_api.common.web.RequestIdFilter.currentRequestId());
        ApiResponse<java.util.Map<String, String>> body = ApiResponse.<java.util.Map<String, String>>builder()
                .status(status)
                .success(false)
                .message(message)
                .data(data)
                .timestamp(LocalDateTime.now())
                .build();
        OBJECT_MAPPER.writeValue(response.getWriter(), body);
    }
}
