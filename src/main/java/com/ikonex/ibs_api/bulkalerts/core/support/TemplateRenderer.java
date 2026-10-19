package com.ikonex.ibs_api.bulkalerts.core.support;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills {{placeholder}} tokens in templates.
 * <ul>
 *   <li>Placeholders are case-sensitive; spaces inside braces are allowed: {{ customerName }}.</li>
 *   <li>A placeholder with no value renders as an empty string, never as the raw token,
 *       so a customer never sees "{{amount}}".</li>
 *   <li>In HTML email bodies, values are HTML-escaped so data cannot inject markup.</li>
 *   <li>Sensitive values (OTP) can be replaced with a mask for the stored copy.</li>
 * </ul>
 */
@Component
public class TemplateRenderer {

    private static final Pattern TOKEN = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
    public static final String MASK = "******";

    public String render(String template, Map<String, String> values, boolean html) {
        return render(template, values, html, Set.of());
    }

    /**
     * @param masked keys whose value is replaced by {@link #MASK}
     */
    public String render(String template, Map<String, String> values, boolean html, Set<String> masked) {
        if (template == null) {
            return null;
        }
        Matcher m = TOKEN.matcher(template);
        StringBuilder out = new StringBuilder(template.length() + 32);
        while (m.find()) {
            String key = m.group(1);
            String value = masked.contains(key) ? MASK : values.getOrDefault(key, "");
            if (html) {
                value = HtmlUtils.htmlEscape(value);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** All placeholder names used in the given templates, in first-seen order. */
    public Set<String> placeholdersIn(String... templates) {
        Set<String> found = new LinkedHashSet<>();
        for (String template : templates) {
            if (template == null) continue;
            Matcher m = TOKEN.matcher(template);
            while (m.find()) {
                found.add(m.group(1));
            }
        }
        return found;
    }

    /** Placeholders used in the templates that are not in the allowed set. */
    public List<String> unknownPlaceholders(Collection<String> allowed, String... templates) {
        List<String> unknown = new ArrayList<>();
        for (String name : placeholdersIn(templates)) {
            if (!allowed.contains(name)) {
                unknown.add(name);
            }
        }
        return unknown;
    }

    /** SMS parts: 160 chars for GSM-7 text, 70 when the message contains other characters (emoji etc.). */
    public static int smsParts(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        boolean gsm = text.chars().allMatch(c -> c < 128);
        int single = gsm ? 160 : 70;
        int multi = gsm ? 153 : 67;
        return text.length() <= single ? 1 : (int) Math.ceil(text.length() / (double) multi);
    }
}
