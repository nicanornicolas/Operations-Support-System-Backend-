package com.ikonex.ibs_api.analytics.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class RevenueShareMath {

    private RevenueShareMath() {
    }

    public static BigDecimal sharePercent(BigDecimal part, BigDecimal total) {
        BigDecimal safePart = part == null ? BigDecimal.ZERO : part;
        BigDecimal safeTotal = total == null ? BigDecimal.ZERO : total;
        if (safeTotal.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return safePart
                .multiply(BigDecimal.valueOf(100))
                .divide(safeTotal, 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal healthScore(Integer cpuUsage, Long freeMemory, Long totalMemory, Integer latencyMs) {
        BigDecimal cpuPenalty = BigDecimal.valueOf(cpuUsage == null ? 0 : cpuUsage)
                .multiply(BigDecimal.valueOf(0.4));
        BigDecimal memoryPenalty = memoryUsedPercent(freeMemory, totalMemory)
                .multiply(BigDecimal.valueOf(0.4));
        BigDecimal latencyPenalty = BigDecimal.valueOf(latencyMs == null ? 0 : latencyMs)
                .divide(BigDecimal.valueOf(500), 6, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(20));
        BigDecimal score = BigDecimal.valueOf(100).subtract(cpuPenalty).subtract(memoryPenalty).subtract(latencyPenalty);
        if (score.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (score.compareTo(BigDecimal.valueOf(100)) > 0) {
            return BigDecimal.valueOf(100).setScale(2, RoundingMode.HALF_UP);
        }
        return score.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal memoryUsedPercent(Long freeMemory, Long totalMemory) {
        if (totalMemory == null || totalMemory <= 0) {
            return BigDecimal.ZERO;
        }
        long safeFree = Math.max(0L, freeMemory == null ? 0L : freeMemory);
        long used = Math.max(0L, totalMemory - safeFree);
        return BigDecimal.valueOf(used)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(totalMemory), 6, RoundingMode.HALF_UP);
    }
}
