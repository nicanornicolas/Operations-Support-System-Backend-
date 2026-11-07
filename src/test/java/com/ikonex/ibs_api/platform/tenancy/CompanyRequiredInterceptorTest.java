package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "All companies" is a read-only overview: a SYSADMIN needs a selected company to change company data. */
class CompanyRequiredInterceptorTest {

    static class Actions {
        public void companyWrite() { }

        @PlatformWrite("test")
        public void platformWrite() { }
    }

    @PlatformWrite("test")
    static class PlatformActions {
        public void anything() { }
    }

    private static HandlerMethod action(Object bean, String name) throws NoSuchMethodException {
        return new HandlerMethod(bean, bean.getClass().getMethod(name));
    }

    private static void signIn(String role, String company) {
        UserPrincipal user = UserPrincipal.builder().username("u").role(role).companyId(company).companyScope(company).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    private static boolean handle(String mode, String method, HandlerMethod handler) {
        return new CompanyRequiredInterceptor(mode)
                .preHandle(new MockHttpServletRequest(method, "/api/v1/expenses/42"), new MockHttpServletResponse(), handler);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void sysadminViewingAllCompaniesCannotChangeCompanyData() throws Exception {
        signIn("SYSADMIN", null);
        TenantContext.bind(new Binding(null, Scope.PLATFORM, "u", null, null));

        CodedApiException refused = assertThrows(CodedApiException.class,
                () -> handle("ENFORCE", "POST", action(new Actions(), "companyWrite")));
        assertEquals(CompanyRequiredInterceptor.ERROR_COMPANY_REQUIRED, refused.getCode());
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        for (String method : List.of("PUT", "PATCH", "DELETE")) {
            assertThrows(CodedApiException.class, () -> handle("ENFORCE", method, action(new Actions(), "companyWrite")));
        }
    }

    @Test
    void readsAndPlatformActionsStayAllowed() throws Exception {
        signIn("SYSADMIN", null);
        TenantContext.bind(new Binding(null, Scope.PLATFORM, "u", null, null));

        assertTrue(handle("ENFORCE", "GET", action(new Actions(), "companyWrite")));
        assertTrue(handle("ENFORCE", "POST", action(new Actions(), "platformWrite")));
        assertTrue(handle("ENFORCE", "DELETE", action(new PlatformActions(), "anything")));
    }

    @Test
    void withACompanySelectedTheSysadminWorksNormally() throws Exception {
        signIn("SYSADMIN", null);
        TenantContext.bind(new Binding(UUID.randomUUID(), Scope.TENANT, "u", null, "CMP-BDK-001"));
        assertTrue(handle("ENFORCE", "POST", action(new Actions(), "companyWrite")));
    }

    @Test
    void everyoneElseIsNeverAffected() throws Exception {
        for (String role : List.of("01", "02", "03", "04", "05")) {
            signIn(role, "CMP-BDK-001");
            assertTrue(handle("ENFORCE", "POST", action(new Actions(), "companyWrite")), role);
        }
        SecurityContextHolder.clearContext();                       // callbacks, portal, RADIUS
        assertTrue(handle("ENFORCE", "POST", action(new Actions(), "companyWrite")));
    }

    @Test
    void logModeAllowsAndOffIgnoresAndATypoStopsStartup() throws Exception {
        signIn("SYSADMIN", null);
        assertTrue(handle("LOG", "POST", action(new Actions(), "companyWrite")));
        assertTrue(handle("OFF", "POST", action(new Actions(), "companyWrite")));
        assertThrows(IllegalStateException.class, () -> new CompanyRequiredInterceptor("strict"));
    }

    /**
     * The complete list of what may be changed without a selected company. Adding to it
     * widens what a SYSADMIN can write under "all companies" (and what row security must
     * later allow), so a new entry has to be added here on purpose.
     */
    @Test
    void thePlatformActionListIsExactlyThis() throws Exception {
        TreeSet<String> marked = new TreeSet<>();
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (var candidate : scanner.findCandidateComponents("com.ikonex.ibs_api")) {
            Class<?> controller = Class.forName(candidate.getBeanClassName());
            if (AnnotatedElementUtils.hasAnnotation(controller, PlatformWrite.class)) {
                marked.add(controller.getSimpleName());
            }
            for (Method method : controller.getDeclaredMethods()) {
                if (AnnotatedElementUtils.hasAnnotation(method, PlatformWrite.class)) {
                    marked.add(controller.getSimpleName() + "." + method.getName());
                }
            }
        }
        assertEquals(new TreeSet<>(List.of(
                "AuthController",
                "CompanyController",
                "CompanyLoginDomainController.set",
                "EodController.run",
                "InvestorRegistryController.create",
                "InvestorRegistryController.delete",
                "InvestorRegistryController.invoice",
                "InvestorRegistryController.message",
                "InvestorRegistryController.messageAll",
                "InvestorRegistryController.update",
                "MpesaPullTriggerController.registerPull",
                "MpesaPullTriggerController.triggerPull",
                "NotificationProviderController",
                // paybill register (2026-11-06): a shared-paybill line has no company until assigned;
                // the renewal runs under the account's company
                "PaybillTransactionController.assign",
                "PaybillTransactionController.handled",
                "PaymentController.triggerReconciliation",
                // platform fee book (2026-10-09): payments received, fee terms per company, refresh
                // platform fees: the platform's own book and settings (owner, 2026-10-12)
                "PlatformFeeController.chooseReceivingAccount",
                "PlatformFeeController.ensureCompanyAgreements",
                "PlatformFeeController.payNow",
                "PlatformFeeController.recordPayment",
                "PlatformFeeController.refresh",
                "PlatformFeeController.runReminders",
                "PlatformFeeController.syncLedger",
                "PlatformFeeController.updateTerms",
                "RegionController",
                "SettingsController",
                "SystemSetupController.assignPermission",
                "SystemSetupController.create",
                "SystemSetupController.update",
                // a person's own alert settings: personal, keyed by the account, no company rows (2026-10-30)
                "StaffAlertController.saveMine",
                "SystemUserController",
                "SystemUsersCrudController",
                "WireGuardController")), marked);
    }
}
