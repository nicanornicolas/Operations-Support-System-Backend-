package com.ikonex.ibs_api.platform.tenancy;

import java.util.UUID;

public record TenantProvisionedEvent(UUID tenantId, String code) {
}
