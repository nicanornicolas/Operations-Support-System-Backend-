package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.network.infrastructure.dto.SubscriberProvisioningRequest;

public interface ProvisioningService {
    void provisionSubscriberPppoe(SubscriberProvisioningRequest request);
}