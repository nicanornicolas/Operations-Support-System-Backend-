package com.ikonex.ibs_api.security.permission;

import java.util.Locale;

/** The four catalog flags a menu item exposes. {@link #AUTO} is resolved from the HTTP verb. */
public enum Action {
    AUTO,
    VIEW,
    CREATE,
    EDIT,
    DELETE;

    /** Map an HTTP method to its default action; null when the verb has no catalog meaning. */
    public static Action fromHttpMethod(String httpMethod) {
        if (httpMethod == null) {
            return null;
        }
        return switch (httpMethod.toUpperCase(Locale.ROOT)) {
            case "GET", "HEAD" -> VIEW;
            case "POST" -> CREATE;
            case "PUT", "PATCH" -> EDIT;
            case "DELETE" -> DELETE;
            default -> null;
        };
    }

    /** Resolve this action against the request verb when it is {@link #AUTO}. */
    public Action resolvedFor(String httpMethod) {
        return this == AUTO ? fromHttpMethod(httpMethod) : this;
    }
}
