package com.ikonex.ibs_api.docs;

import com.ikonex.ibs_api.config.SwaggerSecurityConfig;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.util.Base64;

/**
 * Ikonex-branded sign-in page in front of Swagger UI.
 * Writes HTML directly so no JSON wrapper or advice touches it.
 * The logo (src/main/resources/brand/ikonex-logo.png) is embedded in the page,
 * so it shows without opening any extra public URL.
 */
@Hidden
@Controller
public class SwaggerLoginController {

    private static final String GREEN = "#1BA359";
    private static final String GREEN_DARK = "#14814A";
    private static final String INK = "#16181D";

    /** data:image/png;base64,... or "" if the logo file is missing */
    private final String logo = loadLogo();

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
        String logoImg = logo.isEmpty() ? ""
                : "<img class=\"logo\" src=\"" + logo + "\" alt=\"Ikonex\" width=\"120\" height=\"120\">";
        String favicon = logo.isEmpty() ? "" : "<link rel=\"icon\" type=\"image/png\" href=\"" + logo + "\">";

        String html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<meta name=\"robots\" content=\"noindex\">"
                + "<title>Sign in | Ikonex API</title>" + favicon + "<style>"
                + "*{box-sizing:border-box}"
                + "body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;"
                + "font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;color:" + INK + ";padding:16px;"
                + "background:#F3F6F4;border-top:6px solid " + GREEN + "}"
                + ".card{width:100%;max-width:400px;background:#fff;border:1px solid #E1E7E3;border-radius:16px;"
                + "padding:32px 28px 24px;box-shadow:0 10px 30px rgba(20,60,35,.08)}"
                + ".logo{display:block;margin:0 auto 14px}"
                + "h1{font-size:1.3rem;margin:0 0 4px;text-align:center;letter-spacing:-.01em}"
                + "p.sub{margin:0 0 22px;text-align:center;color:#5B6470;font-size:.92rem}"
                + "label{display:block;font-weight:600;font-size:.88rem;margin:0 0 6px}"
                + "input[type=text],input[type=password]{width:100%;height:46px;border:1px solid #CBD3CE;border-radius:10px;"
                + "padding:0 12px;font-size:1rem;margin-bottom:14px;background:#fff;color:" + INK + "}"
                + "input:focus{outline:none;border-color:" + GREEN + ";box-shadow:0 0 0 3px rgba(27,163,89,.18)}"
                + "button{width:100%;height:46px;border:0;border-radius:10px;background:" + GREEN + ";color:#fff;"
                + "font-size:1rem;font-weight:700;cursor:pointer;margin-top:4px}"
                + "button:hover{background:" + GREEN_DARK + "}"
                + "button:focus-visible{outline:3px solid rgba(27,163,89,.35);outline-offset:2px}"
                + ".msg{padding:10px 12px;border-radius:10px;background:#E7F6EE;color:" + GREEN_DARK + ";font-size:.9rem;margin:0 0 14px}"
                + ".err{background:#FBE7E5;color:#B42318}"
                + ".note{margin:16px 0 0;text-align:center;color:#7A828C;font-size:.78rem;line-height:1.4}"
                + "footer{margin-top:18px;color:#7A828C;font-size:.8rem;text-align:center;line-height:1.6}"
                + "footer a{color:" + GREEN_DARK + ";font-weight:600;text-decoration:none}footer a:hover{text-decoration:underline}"
                + "</style></head><body>"
                + "<form class=\"card\" method=\"post\" action=\"" + HtmlUtils.htmlEscape(action) + "\" autocomplete=\"on\">"
                + logoImg
                + "<h1>API Documentation</h1>"
                + "<p class=\"sub\">Ikonex Internet Billing System</p>"
                + message
                + "<label for=\"u\">Username</label>"
                + "<input id=\"u\" type=\"text\" name=\"username\" autocomplete=\"username\" required autofocus>"
                + "<label for=\"p\">Password</label>"
                + "<input id=\"p\" type=\"password\" name=\"password\" autocomplete=\"current-password\" required>"
                + csrfField
                + "<button type=\"submit\">Sign in</button>"
                + "<p class=\"note\">Authorised users only. Sign-ins are recorded.<br>"
                + "You are signed out after 5 minutes without activity.</p>"
                + "</form>"
                + "<footer>&copy; " + Year.now().getValue() + " Ikonex Systems<br>"
                + "Contact: <a href=\"https://ikonexsystems.com\" target=\"_blank\" rel=\"noopener\">ikonexsystems.com</a></footer>"
                + "</body></html>";

        response.setStatus(200);
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getOutputStream().write(html.getBytes(StandardCharsets.UTF_8));
    }

    private static String msg(String cls, String text) {
        return "<p class=\"msg " + cls + "\">" + HtmlUtils.htmlEscape(text) + "</p>";
    }

    private static String loadLogo() {
        ClassPathResource res = new ClassPathResource("brand/ikonex-logo.png");
        if (!res.exists()) return "";
        try (InputStream in = res.getInputStream()) {
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(in.readAllBytes());
        } catch (IOException e) {
            return "";
        }
    }
}