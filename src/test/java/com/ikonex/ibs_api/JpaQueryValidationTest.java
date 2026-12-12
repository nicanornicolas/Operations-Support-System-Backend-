package com.ikonex.ibs_api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import com.ikonex.ibs_api.paymentintegration.config.PaymentAccountStartupValidator;
import com.ikonex.ibs_api.config.HotspotCorsCoverageValidator;

/**
 * Validates that all Spring Data JPA Repositories, derived query methods,
 * and @Query annotations initialize and parse without runtime syntax errors.
 *
 * If any repository has a typo or invalid query (e.g. a method deriving a
 * non-existent property, or an unresolvable JPQL path), the Spring context
 * will fail to start and this test will FAIL.
 *
 * Run with:
 *   ./mvnw test -Dtest=JpaQueryValidationTest
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class JpaQueryValidationTest {

    // These runners hit the DB at startup. We mock them so the test focuses
    // exclusively on validating JPA repository wiring.
    @MockBean
    private PaymentAccountStartupValidator paymentAccountStartupValidator;

    @MockBean
    private HotspotCorsCoverageValidator hotspotCorsCoverageValidator;

    @Test
    void contextLoadsAndValidatesAllJpaQueries() {
        // If any repository has a bad property name (e.g. billingPeriod)
        // or unresolvable HQL path (e.g. JOIN Router), this test FAILS immediately
        // with the exact exception that would otherwise crash production.
    }
}
