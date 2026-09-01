package com.ikonex.ibs_api.contract;

import com.intuit.karate.Results;
import com.intuit.karate.Runner;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ContractTestRunner {

    @Test
    void testAllFeatures() {
        Results results = Runner.path("classpath:features")
                .tags("~@ignore")
                .parallel(1);
        assertTrue(results.getFailCount() == 0, results.getErrorMessages());
    }
}
