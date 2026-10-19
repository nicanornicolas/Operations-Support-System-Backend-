package com.ikonex.ibs_api.common.web;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class SlowRequestLogFilterTest {

    private static SlowRequestLogFilter filter(long thresholdMs) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        return new SlowRequestLogFilter(beans.getBeanProvider(DataSource.class), thresholdMs);
    }

    @Test
    void aSlowRequestIsLoggedWithItsPathStatusAndTime(CapturedOutput output) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/dashboard/operations-cockpit");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(0).doFilter(request, response, new MockFilterChain());

        assertThat(output).contains("SLOW_REQUEST")
                .contains("GET /api/v1/dashboard/operations-cockpit status=200 pool=unknown");
    }

    @Test
    void aQuickRequestIsNotLogged(CapturedOutput output) throws Exception {
        filter(60_000).doFilter(new MockHttpServletRequest("GET", "/api/v1/ping"),
                new MockHttpServletResponse(), new MockFilterChain());

        assertThat(output).doesNotContain("SLOW_REQUEST");
    }

    @Test
    void thePoolStateIsReadFromHikari() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        // not started: Hikari has no pool bean yet, which must not break the request
        beans.addBean("dataSource", new HikariDataSource());

        assertThat(new SlowRequestLogFilter(beans.getBeanProvider(DataSource.class), 0).poolState())
                .isEqualTo("pool=unknown");
    }
}
