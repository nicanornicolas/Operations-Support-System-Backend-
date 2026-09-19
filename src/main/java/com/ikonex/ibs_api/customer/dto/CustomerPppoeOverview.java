package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class CustomerPppoeOverview {
    private List<PppoeAccountSummary> accounts;
    private List<PppoeSubscriptionSummary> subscriptions;
}