package com.nimbo.credit;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Nimbo's educational parameters, not a real bank's eligibility criteria or interest rates. */
final class CreditPolicy {
    private static final int[] BALANCE = {50_000, 500_000, 1_500_000, 3_000_000};
    private static final int[] INCOME = {150_000, 300_000, 600_000, 1_000_000};
    private static final int[] LIMIT = {20_000, 150_000, 300_000, 500_000};

    static int income(int balance) {
        return interpolate(balance, INCOME);
    }

    static int starterLimit(int balance) {
        return roundedLimit(interpolate(balance, LIMIT));
    }

    /** Advertise whole BRL 100 increments without exceeding the calculated eligibility. */
    static int roundedLimit(int cents) {
        return Math.max(0, cents) / 10_000 * 10_000;
    }

    static int referenceBalance(int amount) {
        return Math.clamp(amount, BALANCE[0], BALANCE[3]);
    }

    private static int interpolate(int raw, int[] values) {
        int balance = referenceBalance(raw);
        for (int i = 1; i < BALANCE.length; i++) {
            if (balance <= BALANCE[i]) {
                return values[i - 1]
                        + (int)
                                ((long) (balance - BALANCE[i - 1])
                                        * (values[i] - values[i - 1])
                                        / (BALANCE[i] - BALANCE[i - 1]));
            }
        }
        return values[values.length - 1];
    }

    static int score(long onTime, long late, boolean overdue) {
        return (int)
                Math.clamp(
                        600L
                                + 20 * Math.min(onTime, 20)
                                - 70 * Math.min(late, 15)
                                - (overdue ? 150 : 0),
                        0L,
                        1000L);
    }

    static String tier(int score) {
        return score >= 750 ? "LOW" : score >= 550 ? "MEDIUM" : "HIGH";
    }

    static int rateBps(int score) {
        return score >= 750 ? 200 : score >= 550 ? 300 : 500;
    }

    /**
     * Price amortization: each installment has the same amount in cents, with the total cost
     * disclosed.
     */
    static int installment(int principal, int months, int rateBps) {
        BigDecimal rate = BigDecimal.valueOf(rateBps, 4);
        BigDecimal factor = BigDecimal.ONE.add(rate).pow(months);
        return BigDecimal.valueOf(principal)
                .multiply(rate)
                .multiply(factor)
                .divide(factor.subtract(BigDecimal.ONE), 0, RoundingMode.CEILING)
                .intValueExact();
    }

    static int maxPrincipal(int installmentBudget, int months, int rateBps, int cap) {
        int lo = 0, hi = Math.max(0, cap);
        while (lo < hi) {
            int mid = lo + (hi - lo + 1) / 2;
            if (installment(mid, months, rateBps) <= installmentBudget) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }
}
