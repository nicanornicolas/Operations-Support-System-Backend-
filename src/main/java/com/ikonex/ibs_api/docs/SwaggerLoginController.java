package com.ikonex.ibs_api.docs;

import com.ikonex.ibs_api.config.SwaggerSecurityConfig;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Sign-in page in front of Swagger UI. Writes HTML directly so no JSON wrapper or advice touches it. */
@Hidden
@Controller
public class SwaggerLoginController {

    @PublicEndpoint("GET /swagger-login: sign-in page in front of the API documentation")
    @GetMapping(SwaggerSecurityConfig.LOGIN_PATH)
    public void loginPage(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Object attr = request.getAttribute(CsrfToken.class.getName());
        if (attr == null) attr = request.getAttribute("_csrf");
        String csrfField = "";
        if (attr instanceof CsrfToken csrf) {
            csrfField = "<input type=\"hidden\" name=\"" + HtmlUtils.htmlEscape(csrf.getParameterName())
                    + "\" value=\"" + HtmlUtils.htmlEscape(csrf.getToken()) + "\">";
        }
        String message;
        if (request.getParameter("error") != null) message = msg("err", "Wrong username or password.");
        else if (request.getParameter("locked") != null) message = msg("err", "Too many wrong passwords. Try again later or ask an administrator.");
        else if (request.getParameter("timeout") != null) message = msg("", "You were signed out after 5 minutes without activity.");
        else if (request.getParameter("expired") != null) message = msg("", "Your session ended. Please sign in again.");
        else if (request.getParameter("logout") != null) message = msg("", "You have been signed out.");
        else message = "";
        String action = request.getContextPath() + SwaggerSecurityConfig.LOGIN_PATH;

        String html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<meta name=\"robots\" content=\"noindex\">"
                + "<title>Sign in | IBS API documentation</title><style>"
                + "*{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;"
                + "font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:#f4f5f7;color:#1f2430;padding:16px}"
                + "form{width:100%;max-width:380px;background:#fff;border:1px solid #e3e6eb;border-radius:14px;padding:28px}"
                + "h1{font-size:1.35rem;margin:0 0 4px;text-align:center}p.sub{margin:0 0 20px;text-align:center;color:#5d6472;font-size:.92rem}"
                + "label{display:block;font-weight:600;font-size:.9rem;margin:0 0 6px}"
                + "input[type=text],input[type=password]{width:100%;height:44px;border:1px solid #cdd2da;border-radius:8px;"
                + "padding:0 12px;font-size:1rem;margin-bottom:14px}input:focus{outline:none;border-color:#2f6fde}"
                + "button{width:100%;height:44px;border:0;border-radius:8px;background:#2f6fde;color:#fff;font-size:1rem;font-weight:600;cursor:pointer}"
                + ".msg{padding:10px 12px;border-radius:8px;background:#e5eefc;color:#2f6fde;font-size:.9rem;margin:0 0 14px}"
                + ".err{background:#fbe7e5;color:#c8372d}.note{margin:14px 0 0;text-align:center;color:#8a909c;font-size:.8rem}"
                + "</style></head><body>"
                + "<form method=\"post\" action=\"" + HtmlUtils.htmlEscape(action) + "\" autocomplete=\"on\">"
                + "<h1>IBS API documentation</h1><p class=\"sub\">Sign in to see the API.</p>"
                + message
                + "<label for=\"u\">Username</label><input id=\"u\" type=\"text\" name=\"username\" autocomplete=\"username\" required autofocus>"
                + "<label for=\"p\">Password</label><input id=\"p\" type=\"password\" name=\"password\" autocomplete=\"current-password\" required>"
                + csrfField
                + "<button type=\"submit\">Sign in</button>"
                + "<p class=\"note\">Sign-ins are recorded. You are signed out after 5 minutes without activity.</p>"
                + "</form></body></html>";

        response.setStatus(200);
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getOutputStream().write(html.getBytes(StandardCharsets.UTF_8));
    }

    private static String msg(String cls, String text) {
        return "<p class=\"msg " + cls + "\">" + HtmlUtils.htmlEscape(text) + "</p>";
    }
}
