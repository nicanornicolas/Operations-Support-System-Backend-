package com.ikonex.ibs_api.systemsetup.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** SYSADMIN-only body for linking a Network Partner (role 04) user to an investor party. */
public record LinkInvestorRequest(@NotNull UUID investorId) {
}
