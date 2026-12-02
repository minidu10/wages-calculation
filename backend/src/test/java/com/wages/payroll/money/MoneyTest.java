package com.wages.payroll.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void roundsHalfUpOnlyAtTheEnd() {
        assertThat(Money.divideHalfUp(5, 2)).isEqualTo(3);   // 2.5 -> 3
        assertThat(Money.divideHalfUp(7, 3)).isEqualTo(2);   // 2.33 -> 2
        assertThat(Money.divideHalfUp(8, 3)).isEqualTo(3);   // 2.67 -> 3
        assertThat(Money.divideHalfUp(0, 7)).isZero();
    }

    @Test
    void statutoryPercentagesOnWorkbookBasic() {
        long basic = 120_000; // Rs 1,200.00
        assertThat(Money.percentOf(basic, 8)).isEqualTo(9_600);   // EPF employee Rs 96
        assertThat(Money.percentOf(basic, 12)).isEqualTo(14_400); // EPF employer Rs 144
        assertThat(Money.percentOf(basic, 3)).isEqualTo(3_600);   // ETF Rs 36
        assertThat(Money.employerStatutoryCents(basic)).isEqualTo(18_000);
    }

    @Test
    void oddBasicRoundsEachContributionHalfUp() {
        assertThat(Money.percentOf(12_345, 8)).isEqualTo(988);   // 987.6
        assertThat(Money.percentOf(12_345, 12)).isEqualTo(1_481); // 1481.4
        assertThat(Money.percentOf(12_345, 3)).isEqualTo(370);   // 370.35
    }

    @Test
    void overflowIsAnErrorNotASilentWrap() {
        assertThatThrownBy(() -> Money.percentOf(Long.MAX_VALUE, 12)).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.divideHalfUp(-1, 2)).isInstanceOf(IllegalArgumentException.class);
    }
}
