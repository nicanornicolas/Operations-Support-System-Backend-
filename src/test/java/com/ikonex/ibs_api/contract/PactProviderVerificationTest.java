package com.ikonex.ibs_api.contract;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactBroker;
import au.com.dius.pact.provider.junitsupport.loader.PactBrokerAuth;
import com.ikonex.ibs_api.config.HotspotCorsCoverageValidator;
import com.ikonex.ibs_api.paymentintegration.config.PaymentAccountStartupValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"test", "pact"})
@Provider("IBS_Backend_SpringBoot")
@PactBroker(
        url = "${PACT_BROKER_BASE_URL:}",
        authentication = @PactBrokerAuth(token = "${PACT_BROKER_TOKEN:}")
)
@EnabledIfEnvironmentVariable(named = "PACT_BROKER_BASE_URL", matches = ".+")
@ExtendWith(PactVerificationInvocationContextProvider.class)
public class PactProviderVerificationTest {

    @LocalServerPort
    private int port;

    @MockBean
    private PaymentAccountStartupValidator paymentAccountStartupValidator;

    @MockBean
    private HotspotCorsCoverageValidator hotspotCorsCoverageValidator;

    @BeforeEach
    void setup(PactVerificationContext context) {
        context.setTarget(new HttpTestTarget("localhost", port));
    }

    @TestTemplate
    void verifyPactInteractions(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("active hotspot packages exist")
    public void activeHotspotPackagesExist() {
        // H2 schema is auto-created by application-pact.yml (ddl-auto: create)
        // Seed minimal rows via JpaRepository or @Sql when frontend publishes consumer pacts
    }

    @State("authenticated admin exists")
    public void authenticatedAdminExists() {
        // Admin user exists for JWT authentication
    }

    @State("network router topology available")
    public void networkRouterTopologyAvailable() {
        // Router topology data exists
    }

    @State("PPPoE packages seeded")
    public void pppoePackagesSeeded() {
        // PPPoE package data exists
    }

    @State("customer with id 1 exists")
    public void customerWithIdExists() {
        // Customer with ID 1 exists
    }

    @State("finance ledger has postings")
    public void financeLedgerHasPostings() {
        // Finance ledger data exists
    }
}
