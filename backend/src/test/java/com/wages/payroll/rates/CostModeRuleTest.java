package com.wages.payroll.rates;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.masterdata.Enums.CostMode;

/** Cases taken from the company's rate workbook (amounts in cents). */
class CostModeRuleTest {

    @Test
    void additiveRatesFromTheMainFactory() {
        // LWAGP001: full 2080 = basic 1200 + allowance 880
        assertThatCode(() -> JobRateController.validateCostMode(CostMode.ADDITIVE, 120_000, 88_000, 208_000))
                .doesNotThrowAnyException();
        // LWSKP002: 2500 = 1200 + 1300
        assertThatCode(() -> JobRateController.validateCostMode(CostMode.ADDITIVE, 120_000, 130_000, 250_000))
                .doesNotThrowAnyException();
    }

    @Test
    void costInclusiveRatesFromHuskCuttingAndSooriyawewaAlt() {
        // Husk cutting: target 2000 = 1200 + 620 + 180 (12% + 3% of 1200)
        assertThatCode(() -> JobRateController.validateCostMode(CostMode.COST_INCLUSIVE, 120_000, 62_000, 200_000))
                .doesNotThrowAnyException();
        // Sooriyawewa alternative: 3500 = 1200 + 2120 + 180
        assertThatCode(() -> JobRateController.validateCostMode(CostMode.COST_INCLUSIVE, 120_000, 212_000, 350_000))
                .doesNotThrowAnyException();
    }

    @Test
    void inconsistentNumbersAreRejected() {
        assertThatThrownBy(() -> JobRateController.validateCostMode(CostMode.ADDITIVE, 120_000, 88_000, 208_001))
                .isInstanceOf(ApiException.class).hasMessageContaining("208000");
        // the husk-cutting figures are NOT additive
        assertThatThrownBy(() -> JobRateController.validateCostMode(CostMode.ADDITIVE, 120_000, 62_000, 200_000))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> JobRateController.validateCostMode(CostMode.COST_INCLUSIVE, 120_000, 88_000, 208_000))
                .isInstanceOf(ApiException.class).hasMessageContaining("18000");
    }
}
