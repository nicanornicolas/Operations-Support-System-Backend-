package com.ikonex.ibs_api.finance.coa.repository;

import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;

public class CoaSpecifications {

    public static Specification<AccountPosting> hasAccountCode(String accountCode) {
        return (root, query, cb) -> {
            if (accountCode == null || accountCode.isBlank()) {
                return cb.conjunction();
            }
            return cb.equal(root.get("accountCode"), accountCode);
        };
    }

    public static Specification<AccountPosting> occurredBetween(LocalDateTime fromDate, LocalDateTime toDate) {
        return (root, query, cb) -> {
            if (fromDate == null && toDate == null) {
                return cb.conjunction();
            }
            if (fromDate != null && toDate != null) {
                return cb.between(root.get("occurredAt"), fromDate, toDate);
            }
            if (fromDate != null) {
                return cb.greaterThanOrEqualTo(root.get("occurredAt"), fromDate);
            }
            return cb.lessThanOrEqualTo(root.get("occurredAt"), toDate);
        };
    }
}
