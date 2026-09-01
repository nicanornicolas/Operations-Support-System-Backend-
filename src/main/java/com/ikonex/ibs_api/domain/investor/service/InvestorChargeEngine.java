package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.entity.CalculationBasis;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareRule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;

@Slf4j
@Service
public class InvestorChargeEngine {

    public BigDecimal calculateMaintenanceFee(List<RevenueShareRule> rules, BigDecimal grossRevenue, int activeSubscribers) {
        if (rules == null || rules.isEmpty()) {
            return BigDecimal.ZERO;
        }

        BigDecimal totalFee = BigDecimal.ZERO;

        for (RevenueShareRule rule : rules) {
            if (!Boolean.TRUE.equals(rule.getIsActive())) {
                continue;
            }

            BigDecimal fee = calculateFeeForRule(rule, grossRevenue, activeSubscribers);
            totalFee = totalFee.add(fee);
        }

        return totalFee;
    }

    private BigDecimal calculateFeeForRule(RevenueShareRule rule, BigDecimal grossRevenue, int activeSubscribers) {
        CalculationBasis basis = rule.getCalculationBasis();
        BigDecimal rateValue = rule.getRateValue();

        if (basis == null || rateValue == null) {
            return BigDecimal.ZERO;
        }

        return switch (basis) {
            case PERCENTAGE_OF_GROSS -> {
                if (grossRevenue == null) {
                    yield BigDecimal.ZERO;
                }
                yield grossRevenue.multiply(rateValue).divide(new BigDecimal("100"));
            }
            case FIXED_PER_ACTIVE_SUBSCRIBER -> {
                if (activeSubscribers <= 0) {
                    yield BigDecimal.ZERO;
                }
                yield rateValue.multiply(new BigDecimal(activeSubscribers));
            }
            case FIXED_MONTHLY -> rateValue;
        };
    }
}
