package com.ikonex.ibs_api.systemsetup;

import com.ikonex.ibs_api.security.Roles;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-44 — RB-0 role registry integrity: every alias resolves to exactly one canonical
 * role_key, every stored code has exactly one key and vice versa, and the key-only
 * placeholders carry no stored code.
 */
class RoleKeysRegistryTest {

    private static final List<String> STORED_CODES =
            List.of("SYSADMIN", "01", "02", "03", "04", "05");

    @Test
    void registryIsInternallyConsistent() {
        assertDoesNotThrow(RoleKeys::validate);
    }

    @Test
    void everyStoredCodeMapsToExactlyOneDistinctKey() {
        Set<String> keys = new HashSet<>();
        for (String code : STORED_CODES) {
            String key = RoleKeys.keyForCode(code).orElseThrow();
            assertEquals(code, RoleKeys.codeForKey(key).orElseThrow(),
                    "key " + key + " must map back to code " + code);
            assertTrue(keys.add(key), "duplicate role_key " + key);
        }
        assertEquals(Roles.CODE_BACKED, keys);
    }

    @Test
    void everyAliasResolvesToExactlyOneKey() {
        for (String alias : RoleCodes.aliases()) {
            Optional<String> resolved = RoleKeys.resolve(alias);
            assertTrue(resolved.isPresent(), "alias " + alias + " must resolve");
            assertTrue(Roles.ALL.contains(resolved.get()), "alias " + alias + " must resolve to a known key");
            assertEquals(resolved, RoleKeys.resolve("ROLE_" + alias), "ROLE_ prefix must be ignored");
        }
    }

    @Test
    void canonicalCodeBackedKeysResolveToThemselves() {
        for (String key : Roles.CODE_BACKED) {
            assertEquals(Optional.of(key), RoleKeys.resolve(key));
        }
    }

    @Test
    void keyOnlyIdentitiesHaveNoStoredCodeYet() {
        for (String key : Roles.CODE_LESS) {
            assertTrue(RoleKeys.codeForKey(key).isEmpty(), key + " must not have a stored code yet");
        }
        // As API labels they collapse onto a stored code until they get their own (split later).
        assertEquals(Optional.of(Roles.MANAGEMENT), RoleKeys.resolve(Roles.CUSTOMER_SERVICE));
        assertEquals(Optional.of(Roles.FINANCE_MANAGER), RoleKeys.resolve(Roles.FINANCE_OFFICER));
    }

    @Test
    void financeOfficerAliasesResolveToFinanceManagerNotInvestor() {
        assertEquals(Optional.of(Roles.FINANCE_MANAGER), RoleKeys.resolve("FINM"));
        assertEquals(Optional.of(Roles.FINANCE_MANAGER), RoleKeys.resolve("FIN"));

        Set<String> authorities = RoleKeys.authoritiesFor("FINANCE_OFFICER");
        assertTrue(authorities.contains("ROLE_03"), authorities.toString());
        assertTrue(authorities.contains("ROLE_FINANCE_MANAGER"), authorities.toString());
        assertTrue(authorities.contains("ROLE_FINM"), authorities.toString());
        assertTrue(authorities.contains("ROLE_FIN"), authorities.toString());
        assertFalse(authorities.contains("ROLE_INVESTOR"), authorities.toString());
    }

    @Test
    void authoritiesCarryCanonicalKeyAndLegacyNames() {
        Set<String> companyAdmin = RoleKeys.authoritiesFor("01");
        assertTrue(companyAdmin.contains("ROLE_01"));
        assertTrue(companyAdmin.contains("ROLE_COMPANY_ADMIN"));
        assertTrue(companyAdmin.contains("ROLE_ADMIN"));

        Set<String> investor = RoleKeys.authoritiesFor("04");
        assertTrue(investor.contains("ROLE_04"));
        assertTrue(investor.contains("ROLE_INVESTOR"));
        assertTrue(investor.contains("ROLE_NETWORK_PARTNER"));

        assertEquals(Set.of("ROLE_WEIRD"), RoleKeys.authoritiesFor("WEIRD"));
    }
}
