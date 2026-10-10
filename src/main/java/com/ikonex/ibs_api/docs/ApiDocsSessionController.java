package com.ikonex.ibs_api.docs;

import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Keeps the Swagger UI page honest about the 5-minute idle rule: a small script watches for activity,
 * keeps the session alive while the person works, and signs them out after the idle time.
 * Both endpoints sit behind the docs sign-in (SwaggerSecurityConfig), they are not public.
 */
@Hidden
@Controller
public class ApiDocsSessionController {

    private final int idleMinutes;

    public ApiDocsSessionController(@Value("${swagger.idle-timeout-minutes:5}") int idleMinutes) {
        this.idleMinutes = idleMinutes;
    }

    @PublicEndpoint("GET /swagger-session/ping: keeps a signed-in API-docs session alive (docs sign-in required)")
    @GetMapping("/swagger-session/ping")
    public void ping(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setStatus(204);
    }

    @PublicEndpoint("GET /swagger-session/watch.js: idle-timeout script for Swagger UI (docs sign-in required)")
    @GetMapping("/swagger-session/watch.js")
    public void watchScript(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        String user = auth == null ? "" : auth.getName();
        String ctx = request.getContextPath();
        String js = """
                (function () {
                  var IDLE = %d * 60 * 1000, CTX = %s, USER = %s;
                  var last = Date.now(), pinged = Date.now(), done = false;
                  function act() { last = Date.now(); }
                  ['mousemove', 'mousedown', 'keydown', 'scroll', 'wheel', 'touchstart'].forEach(function (e) {
                    document.addEventListener(e, act, { passive: true, capture: true });
                  });
                  function out(reason) {
                    if (done) return; done = true;
                    location.href = CTX + '/swagger-logout' + (reason ? '?reason=' + reason : '');
                  }
                  setInterval(function () {
                    var now = Date.now();
                    if (now - last >= IDLE) { out('timeout'); return; }
                    if (last > pinged && now - pinged > 60000) {
                      pinged = now;
                      fetch(CTX + '/swagger-session/ping', { credentials: 'same-origin', cache: 'no-store' })
                        .then(function (r) { if (r.redirected || r.status !== 204) location.href = CTX + '/swagger-login?expired'; })
                        .catch(function () {});
                    }
                  }, 15000);
                  var bar = document.createElement('div');
                  bar.style.cssText = 'position:fixed;top:0;right:0;z-index:9999;background:#1f2430;color:#fff;'
                    + 'font:13px system-ui,sans-serif;padding:6px 12px;border-bottom-left-radius:8px;opacity:.92';
                  var name = document.createElement('span');
                  name.textContent = 'Signed in as ' + USER + ' \\u00b7 ';
                  var link = document.createElement('a');
                  link.href = '#'; link.textContent = 'Sign out'; link.style.color = '#9cc0ff';
                  link.addEventListener('click', function (e) { e.preventDefault(); out(''); });
                  bar.appendChild(name); bar.appendChild(link);
                  document.addEventListener('DOMContentLoaded', function () { document.body.appendChild(bar); });
                  if (document.readyState !== 'loading') document.body.appendChild(bar);
                })();
                """.formatted(idleMinutes, jsString(ctx), jsString(user));
        response.setContentType("application/javascript;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getOutputStream().write(js.getBytes(StandardCharsets.UTF_8));
    }

    /** A safe JavaScript string literal (also safe inside an HTML script context). */
    private static String jsString(String s) {
        StringBuilder b = new StringBuilder("'");
        for (char c : s.toCharArray()) {
            if (c == '\\' || c == '\'' || c == '"' || c == '<' || c == '>' || c == '&' || c < 0x20) {
                b.append(String.format("\\u%04x", (int) c));
            } else {
                b.append(c);
            }
        }
        return b.append('\'').toString();
    }
}
