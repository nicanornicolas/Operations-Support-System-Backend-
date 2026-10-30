package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertType;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import com.ikonex.ibs_api.security.Roles;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class PlatformFeeEmailAlertTest {

    private final PlatformFeeReminderService service = new PlatformFeeReminderService(mock(JdbcTemplate.class),
            mock(CompanyWork.class), mock(PlatformFeeService.class), mock(SmsService.class), mock(StaffAlertService.class));
    private final UUID tenant = UUID.randomUUID();
    private final UUID investor = UUID.randomUUID();
    private final PlatformFeeService.Standing standing = new PlatformFeeService.Standing("OWING", new BigDecimal("1250"),
            LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 15));

    private PlatformFeeReminderService.Owing owing(String kind) {
        return new PlatformFeeReminderService.Owing(UUID.randomUUID(), "AGR-000011", kind, tenant, "CMP-ADR-001",
                "Adrinold", investor, "Adrinold01", "0700000009");
    }

    @Test
    void anInvestorsFeeIsEmailedToTheInvestorAndNoticedToTheCompanysAdmins() {
        ReflectionTestUtils.setField(service, "suspensionEnforced", true);
        List<StaffAlert> alerts = service.emailAlerts(PlatformFeeReminderService.Stage.LAST_DAY, standing,
                owing("INVESTOR"), false);

        assertEquals(2, alerts.size());
        StaffAlert toInvestor = alerts.get(0);
        assertEquals(StaffAlertType.FEE_REMINDER, toInvestor.type());
        assertEquals(investor, toInvestor.audience().investorId());
        assertTrue(toInvestor.audience().roles().isEmpty());
        assertTrue(toInvestor.body().contains("KES 1,250.00"));
        assertTrue(toInvestor.body().contains("New sales stop on: 15 Nov"));
        assertEquals("/finance/investor", toInvestor.link());

        StaffAlert toCompany = alerts.get(1);
        assertEquals(Set.of(Roles.COMPANY_ADMIN), toCompany.audience().roles());
        assertEquals(toInvestor.eventKey() + ":company", toCompany.eventKey());
        assertTrue(toCompany.body().contains("routers held by Adrinold01"));
    }

    @Test
    void aCompanysOwnFeeGoesToItsAdminsOnly() {
        List<StaffAlert> alerts = service.emailAlerts(PlatformFeeReminderService.Stage.STATEMENT, standing,
                owing("COMPANY"), true);

        assertEquals(1, alerts.size());
        assertEquals(Set.of(Roles.COMPANY_ADMIN), alerts.get(0).audience().roles());
        assertEquals("/finance/expenses", alerts.get(0).link());
        assertTrue(alerts.get(0).eventKey().endsWith(":2026-11-10:STATEMENT"));
    }
}
