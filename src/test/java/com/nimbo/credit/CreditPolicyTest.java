package com.nimbo.credit;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;

class CreditPolicyTest {
    @Test void openingBalanceReferenceTiersMatchAgreedPolicy() {
        int[] bases={50_000,500_000,1_500_000,3_000_000};
        int[] incomes={150_000,300_000,600_000,1_000_000};
        int[] limits={20_000,150_000,300_000,500_000};
        for(int i=0;i<bases.length;i++) {
            assertThat(CreditPolicy.income(bases[i])).isEqualTo(incomes[i]);
            assertThat(CreditPolicy.starterLimit(bases[i])).isEqualTo(limits[i]);
        }
        assertThat(CreditPolicy.income(0)).isEqualTo(150_000);
        assertThat(CreditPolicy.income(Integer.MAX_VALUE)).isEqualTo(1_000_000);
    }
    @Test void installmentsUseExactDecimalCalculationAndNeverExceedBudget() {
        assertThat(CreditPolicy.installment(400_000,12,300)).isEqualTo(40_185);
        int max=CreditPolicy.maxPrincipal(45_000,12,300,3_000_000);
        assertThat(CreditPolicy.installment(max,12,300)).isLessThanOrEqualTo(45_000);
        assertThat(CreditPolicy.installment(max+1,12,300)).isGreaterThan(45_000);
    }
}
