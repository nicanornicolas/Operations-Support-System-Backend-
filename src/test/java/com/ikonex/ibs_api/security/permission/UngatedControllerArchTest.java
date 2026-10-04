package com.ikonex.ibs_api.security.permission;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import java.util.Set;

/**
 * RB-2.6 UNGATED guard: every request-mapped method of a controller must be gated by
 * {@code @PreAuthorize}, {@code @RequiresPermission}, or {@code @PublicEndpoint} — on the
 * method or its declaring class.
 *
 * <p><b>RB-2.5 backlog:</b> the controllers below are not inventoried yet. They are
 * waived so the invariant is enforced for new/changed controllers while the per-module
 * inventory proceeds; remove a name from {@link #RB25_BACKLOG} as its module is
 * annotated. This list is the RB-2.5 worklist, not an exemption by design.
 */
@AnalyzeClasses(packages = "com.ikonex.ibs_api", importOptions = ImportOption.DoNotIncludeTests.class)
class UngatedControllerArchTest {

    private static final Set<String> RB25_BACKLOG = Set.of(
            "AdminDashboardController", "AnalyticsController", "ApiErrorController", "AuditLogController",
            "AuthController", "ClientImportController", "CoaController", "CompanyController",
            "Customer360Controller", "CustomerCompensationController", "CustomerController",
            "CustomerDeviceController", "EquipmentController", "ExpenseController",
            "FinanceInvoiceController", "FinanceReportController", "FinanceRevenueController",
            "FinanceVoucherBatchController", "HotspotBrandingController", "HotspotController",
            "HotspotPublicController", "InvestorController", "IpMappingController",
            "LegacyPaymentController", "LiveSessionController", "LocationController",
            "ManualPaymentController", "MpesaPullTriggerController", "NasRouterController",
            "NetPackageController", "NetworkDeviceController", "NetworkRouterController",
            "NotificationProviderController", "OmniSearchController", "OperationsCockpitController",
            "PaymentController", "PaymentProgressController", "PaymentsReceivedController",
            "PppoeController", "ProvisioningController", "PublicBrandingController",
            "RadiusAccountingController", "ReconciliationDayController", "RegionController",
            "RemoteAccessController", "RouterMonitoringController", "RouterOnboardingController",
            "RouterProvisioningController", "SettingsController", "StatementController",
            "StationController", "SubscriberHubController", "SystemSetupController",
            "SystemUserController", "ThreeWayReconciliationController", "TicketController",
            "TriggerPaymentController", "TvPrepaymentController", "UnifiedAnalyticsController",
            "WireGuardController");

    @ArchTest
    static final ArchRule controller_methods_are_gated = ArchRuleDefinition.classes()
            .that().areMetaAnnotatedWith(Controller.class)
            .and().haveSimpleNameNotEndingWith("Test")
            .should(new ArchCondition<>("be gated by @PreAuthorize, @RequiresPermission, or @PublicEndpoint") {
                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    if (RB25_BACKLOG.contains(item.getSimpleName())) {
                        return;
                    }
                    boolean classGated = isGated(item);
                    for (JavaMethod method : item.getMethods()) {
                        if (!method.isMetaAnnotatedWith(RequestMapping.class)) {
                            continue;
                        }
                        if (!classGated && !isGated(method)) {
                            events.add(SimpleConditionEvent.violated(method,
                                    method.getFullName() + " has no @PreAuthorize, @RequiresPermission, or @PublicEndpoint"));
                        }
                    }
                }
            });

    private static boolean isGated(JavaClass type) {
        return type.isAnnotatedWith(PreAuthorize.class)
                || type.isAnnotatedWith(RequiresPermission.class)
                || type.isAnnotatedWith(PublicEndpoint.class);
    }

    private static boolean isGated(JavaMethod method) {
        return method.isAnnotatedWith(PreAuthorize.class)
                || method.isAnnotatedWith(RequiresPermission.class)
                || method.isAnnotatedWith(PublicEndpoint.class);
    }
}
