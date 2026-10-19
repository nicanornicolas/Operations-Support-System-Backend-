package com.ikonex.ibs_api.docs;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Adds the idle-timeout script (and the "signed in as … / Sign out" bar) to Swagger UI's index.html.
 * Runs after Spring Security, so only signed-in docs users ever reach it.
 */
@Component
public class SwaggerUiInjectionFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.equals("/swagger-ui/index.html");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ContentCachingResponseWrapper wrapper = new ContentCachingResponseWrapper(response);
        chain.doFilter(request, wrapper);

        byte[] body = wrapper.getContentAsByteArray();
        String type = wrapper.getContentType();
        if (wrapper.getStatus() != 200 || body.length == 0 || type == null || !type.contains("text/html")) {
            wrapper.copyBodyToResponse();
            return;
        }
        String tag = "<script src=\"" + request.getContextPath() + "/swagger-session/watch.js\"></script>";
        String html = new String(body, StandardCharsets.UTF_8);
        html = html.contains("</body>") ? html.replace("</body>", tag + "</body>") : html + tag;
        byte[] out = html.getBytes(StandardCharsets.UTF_8);
        response.setHeader("Cache-Control", "no-store");
        response.setContentLength(out.length);
        response.getOutputStream().write(out);
    }
}
