package com.ikonex.ibs_api.systemsetup;

import com.ikonex.ibs_api.security.Roles;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves any role label (alpha alias, stored code, or canonical key) to the
 * authoritative {@code role_key}, layering over {@link RoleCodes}.
 *
 * <p>RB-0 makes {@code role_key} the stored identity while the six legacy stored codes
 * remain the immutable compatibility vocabulary. At launch the mapping is 1:1. The
 * {@code CUSTOMER_SERVICE} and {@code FINANCE_OFFICER} conflation is split at the
 * identity layer in a later stage, so those two labels still resolve through their
 * stored code ({@code 02} / {@code 04}) until a migration gives them their own codes.
 *
 * <p>{@link #validate()} is invoked at startup (see
 * {@code RoleKeysStartupValidator}) and fails fast on an alias collision.
 */
public final class RoleKeys {

    /** Legacy stored code -> canonical role_key. The six live codes, 1:1. */
    private static final Map<String, String> CODE_TO_KEY = Map.of(
            Roles.CODE_SYSADMIN, Roles.SYSADMIN,
            Roles.CODE_COMPANY_ADMIN, Roles.COMPANY_ADMIN,
            Roles.CODE_MANAGEMENT, Roles.MANAGEMENT,
            Roles.CODE_FINANCE_MANAGER, Roles.FINANCE_MANAGER,
            Roles.CODE_INVESTOR, Roles.INVESTOR,
            Roles.CODE_CUSTOMER, Roles.CUSTOMER);

    private static final Map<String, String> KEY_TO_CODE = invert(CODE_TO_KEY);

    /** Immutable label -> authority set, precomputed once so the JWT hot path does no work. */
    private static final Map<String, Set<String>> AUTHORITIES = buildAuthorities();

    private RoleKeys() {}

    private static Map<String, String> invert(Map<String, String> source) {
        Map<String, String> inverted = new HashMap<>();
        source.forEach((code, key) -> inverted.put(key, code));
        return Map.copyOf(inverted);
    }

    /** Resolve any alias, stored code, or role_key to the canonical role_key. */
    public static Optional<String> resolve(String role) {
        if (role == null || role.isBlank()) {
            return Optional.empty();
        }
        String trimmed = strip(role);
        if (Roles.CODE_BACKED.contains(trimmed)) {
            return Optional.of(trimmed);
        }
        return RoleCodes.normalize(trimmed).map(CODE_TO_KEY::get);
    }

    /** The stored compatibility code for a role label, when it has one. */
    public static Optional<String> codeFor(String role) {
        return resolve(role).flatMap(RoleKeys::codeForKey);
    }

    public static Optional<String> codeForKey(String roleKey) {
        return Optional.ofNullable(KEY_TO_CODE.get(strip(roleKey)));
    }

    public static Optional<String> keyForCode(String storedCode) {
        return Optional.ofNullable(CODE_TO_KEY.get(strip(storedCode)));
    }

    /**
     * Authorities the JWT filter should grant for a role claim: the canonical
     * {@code ROLE_<role_key>}, plus transition-only legacy authorities (the stored code
     * and the alpha aliases) so existing {@code @PreAuthorize("04")} / {@code hasRole('ADMIN')}
     * gates keep working. Unknown labels keep the previous {@code ROLE_<label>} behaviour.
     */
    public static Set<String> authoritiesFor(String role) {
        if (role == null || role.isBlank()) {
            return Set.of();
        }
        Set<String> cached = AUTHORITIES.get(strip(role));
        return cached != null ? cached : Set.of("ROLE_" + strip(role));
    }

    private static Map<String, Set<String>> buildAuthorities() {
        Set<String> labels = new HashSet<>(RoleCodes.aliases());
        labels.addAll(Roles.ALL);
        labels.addAll(CODE_TO_KEY.keySet());
        Map<String, Set<String>> map = new HashMap<>();
        for (String label : labels) {
            map.put(label, computeAuthorities(label));
        }
        return Map.copyOf(map);
    }

    private static Set<String> computeAuthorities(String role) {
        Optional<String> code = codeFor(role);
        if (code.isEmpty()) {
            return Set.of("ROLE_" + strip(role));
        }
        String storedCode = code.get();
        Set<String> authorities = new LinkedHashSet<>();
        authorities.add("ROLE_" + storedCode);
        authorities.add("ROLE_" + CODE_TO_KEY.get(storedCode));
        for (String alias : RoleCodes.aliases()) {
            if (storedCode.equals(RoleCodes.normalize(alias).orElse(null))) {
                authorities.add("ROLE_" + alias);
            }
        }
        return Set.copyOf(authorities);
    }

    private static String strip(String role) {
        String value = role.trim().toUpperCase(Locale.ROOT);
        return value.startsWith("ROLE_") ? value.substring(5) : value;
    }

    /**
     * Fail-fast integrity check. Aliases must resolve to exactly one stored code/key, the
     * six codes must map to six distinct keys, and the key-only placeholders must not have
     * a stored code yet.
     */
    public static void validate() {
        if (CODE_TO_KEY.size() != 6) {
            throw new IllegalStateException("RB-0 role registry must map exactly six stored codes");
        }
        if (new HashSet<>(CODE_TO_KEY.values()).size() != CODE_TO_KEY.size()) {
            throw new IllegalStateException("RB-0 role registry has duplicate role_keys: " + CODE_TO_KEY);
        }
        if (!CODE_TO_KEY.values().containsAll(Roles.CODE_BACKED)
                || !Roles.CODE_BACKED.containsAll(CODE_TO_KEY.values())) {
            throw new IllegalStateException("RB-0 code-backed keys do not match the registry: " + CODE_TO_KEY.values());
        }
        for (String key : Roles.CODE_LESS) {
            if (CODE_TO_KEY.containsValue(key)) {
                throw new IllegalStateException("role_key " + key + " is key-only but has a stored code");
            }
        }
        Set<String> union = new HashSet<>(Roles.CODE_BACKED);
        if (!union.addAll(Roles.CODE_LESS) || !union.equals(Roles.ALL)) {
            throw new IllegalStateException("role_key constants are not partitioned into code-backed/code-less");
        }
        for (String alias : RoleCodes.aliases()) {
            String code = RoleCodes.normalize(alias).orElse(null);
            if (code == null || !CODE_TO_KEY.containsKey(code)) {
                throw new IllegalStateException("alias '" + alias + "' does not resolve to a known stored code");
            }
            if (Roles.CODE_BACKED.contains(alias) && !alias.equals(CODE_TO_KEY.get(code))) {
                throw new IllegalStateException("alias collision: '" + alias + "' resolves to " + CODE_TO_KEY.get(code));
            }
        }
    }
}
