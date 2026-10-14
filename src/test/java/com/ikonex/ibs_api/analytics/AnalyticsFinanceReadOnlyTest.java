package com.ikonex.ibs_api.analytics;

import com.ikonex.ibs_api.analytics.controller.AnalyticsController;
import com.ikonex.ibs_api.analytics.controller.UnifiedAnalyticsController;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportController;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PutMapping;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Finance (03) reads analytics and changes nothing there (owner decision 2026-10-12). */
class AnalyticsFinanceReadOnlyTest {

    @Test
    void financeMayReadEveryAnalyticsController() {
        for (Class<?> c : List.of(AnalyticsController.class, UnifiedAnalyticsController.class, AnalyticsReportController.class)) {
            assertTrue(c.getAnnotation(PreAuthorize.class).value().contains("'03'"), c.getSimpleName());
        }
    }

    @Test
    void financeMayNotChangeTargets() {
        var put = Arrays.stream(AnalyticsReportController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PutMapping.class)).toList();
        assertFalse(put.isEmpty());
        put.forEach(m -> assertFalse(m.getAnnotation(PreAuthorize.class).value().contains("'03'"), m.getName()));
    }
}
