package com.nimbo.credit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CreditPolicyTest {
    @Test
    void openingBalanceReferenceTiersMatchAgreedPolicy() {
        int[] bases = {50_000, 500_000, 1_500_000, 3_000_000};
        int[] incomes = {150_000, 300_000, 600_000, 1_000_000};
        int[] limits = {20_000, 150_000, 300_000, 500_000};
        for (int i = 0; i < bases.length; i++) {
            assertThat(CreditPolicy.income(bases[i])).isEqualTo(incomes[i]);
            assertThat(CreditPolicy.starterLimit(bases[i])).isEqualTo(limits[i]);
        }
        assertThat(CreditPolicy.income(0)).isEqualTo(150_000);
        assertThat(CreditPolicy.income(Integer.MAX_VALUE)).isEqualTo(1_000_000);
    }

    @Test
    void approvedLimitsAlwaysRoundDownToWholeHundreds() {
        int previous = 0;
        for (int opening = 50_000; opening <= 3_000_000; opening += 13_731) {
            int limit = CreditPolicy.starterLimit(opening);
            assertThat(limit % 10_000).isZero();
            assertThat(limit).isGreaterThanOrEqualTo(previous);
            previous = limit;
        }
        assertThat(CreditPolicy.roundedLimit(9999)).isZero();
        assertThat(CreditPolicy.roundedLimit(10000)).isEqualTo(10000);
        assertThat(CreditPolicy.roundedLimit(14999)).isEqualTo(10000);
        assertThat(CreditPolicy.roundedLimit(-1)).isZero();
    }

    @Test
    void installmentsUseExactDecimalCalculationAndNeverExceedBudget() {
        assertThat(CreditPolicy.installment(400_000, 12, 300)).isEqualTo(40_185);
        int max = CreditPolicy.maxPrincipal(45_000, 12, 300, 3_000_000);
        assertThat(CreditPolicy.installment(max, 12, 300)).isLessThanOrEqualTo(45_000);
        assertThat(CreditPolicy.installment(max + 1, 12, 300)).isGreaterThan(45_000);
    }
}
