package com.ikonex.ibs_api;

import com.ikonex.ibs_api.customer.scheduler.CustomerDeviceSyncScheduler;
import com.ikonex.ibs_api.customer.scheduler.DisconnectScheduler;
import com.ikonex.ibs_api.customer.scheduler.ExpiryScheduler;
import com.ikonex.ibs_api.customer.scheduler.SmsScheduler;
import com.ikonex.ibs_api.config.EntityTableCollisionValidator;
import com.ikonex.ibs_api.networkdevice.scheduler.DeviceHealthScheduler;
import com.ikonex.ibs_api.networkdevice.scheduler.DeviceStatusScheduler;
import com.ikonex.ibs_api.networkdevice.scheduler.SessionExpiryScheduler;
import com.ikonex.ibs_api.networkdevice.service.HotspotReconciliationService;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.networkdiscovery.scheduler.RouterDiscoveryScheduler;
import com.ikonex.ibs_api.tickets.scheduler.SlaEscalationScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
		"spring.profiles.active=test",
		"spring.task.scheduling.enabled=false"
})
@AutoConfigureMockMvc
class IbsApiApplicationTests {

	@Autowired private MockMvc mockMvc;
	@Autowired private JwtUtil jwtUtil;
	@Autowired private EntityTableCollisionValidator entityTableCollisionValidator;

	@MockitoBean private CustomerDeviceSyncScheduler customerDeviceSyncScheduler;
	@MockitoBean private DeviceHealthScheduler deviceHealthScheduler;
	@MockitoBean private DeviceStatusScheduler deviceStatusScheduler;
	@MockitoBean private DisconnectScheduler disconnectScheduler;
	@MockitoBean private ExpiryScheduler expiryScheduler;
	@MockitoBean private HotspotReconciliationService hotspotReconciliationService;
	@MockitoBean private RouterDiscoveryScheduler routerDiscoveryScheduler;
	@MockitoBean private SessionExpiryScheduler sessionExpiryScheduler;
	@MockitoBean private SlaEscalationScheduler slaEscalationScheduler;
	@MockitoBean private SmsScheduler smsScheduler;

	@Test
	void contextLoads() {
	}

	@Test
	void jpaEntitiesDoNotMapMultipleClassesToSamePhysicalTable() {
		org.assertj.core.api.Assertions.assertThat(entityTableCollisionValidator.countDuplicatePhysicalTables()).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {"01", "02", "ADMIN", "SYSADMIN"})
	void systemOrAdminRolesCanReachClientImportEndpoint(String role) throws Exception {
		String token = jwtUtil.generateToken("system-user", role, "ST-1", "CO-1");

		mockMvc.perform(multipart("/api/v1/clients/import")
						.file(emptyCsv())
						.param("dryRun", "true")
						.header("Authorization", "Bearer " + token))
				.andExpect(status().isOk());
	}

	@Test
	void customerRoleCannotReachClientImportEndpoint() throws Exception {
		String token = jwtUtil.generateToken("customer", "05", "ST-1", "CO-1");

		mockMvc.perform(multipart("/api/v1/clients/import")
						.file(emptyCsv())
						.param("dryRun", "true")
						.header("Authorization", "Bearer " + token))
				.andExpect(status().isForbidden());
	}

	@Test
	void missingTokenCannotReachClientImportEndpoint() throws Exception {
		mockMvc.perform(multipart("/api/v1/clients/import")
						.file(emptyCsv())
						.param("dryRun", "true"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void emptyBearerTokenCannotReachClientImportEndpoint() throws Exception {
		mockMvc.perform(multipart("/api/v1/clients/import")
						.file(emptyCsv())
						.param("dryRun", "true")
						.header("Authorization", "Bearer "))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void invalidTokenCannotReachClientImportEndpoint() throws Exception {
		mockMvc.perform(multipart("/api/v1/clients/import")
						.file(emptyCsv())
						.param("dryRun", "true")
						.header("Authorization", "Bearer not-a-jwt"))
				.andExpect(status().isUnauthorized());
	}

	private MockMultipartFile emptyCsv() {
		return new MockMultipartFile(
				"file",
				"users.csv",
				"text/csv",
				"".getBytes(StandardCharsets.UTF_8)
		);
	}

}
