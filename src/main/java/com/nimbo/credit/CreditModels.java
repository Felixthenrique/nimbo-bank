package com.nimbo.credit;

import com.nimbo.account.Transaction;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class CreditModels {
    private CreditModels() {}

    public record Profile(
            int score,
            String riskTier,
            int simulatedIncomeCents,
            int referenceBalanceCents,
            int starterLimitCents,
            long outstandingDebtCents,
            long monthlyCommitmentCents,
            int monthlyCapacityCents,
            int installmentBudgetCents,
            int loanRateBps,
            int maximumLoan12MonthsCents,
            boolean overdue,
            long paidOnTime,
            long paidLate) {}

    public record Card(
            boolean issued,
            String holderName,
            Integer totalLimitCents,
            Integer availableLimitCents,
            Integer usedLimitCents,
            String maskedNumber,
            boolean blocked,
            boolean locked,
            LocalDate closingDate,
            LocalDate dueDate,
            Integer currentInvoiceCents) {}

    public record CardAccessStatus(Instant expiresAt, long remainingSeconds) {}

    public record CardDetails(
            String holderName,
            String cardNumber,
            String cvv,
            String expiration,
            boolean simulated,
            Instant accessExpiresAt,
            long accessRemainingSeconds) {
        @Override
        public String toString() {
            return "CardDetails[simulated=true]";
        }
    }

    public record CatalogItem(
            UUID catalogId,
            String itemName,
            String merchant,
            String category,
            String story,
            int amountCents,
            int maxInstallments) {}

    public record CardPurchase(
            UUID purchaseId,
            String merchant,
            int amountCents,
            int installments,
            Instant purchasedAt,
            UUID catalogId,
            String itemName) {}

    public record PurchaseLine(
            UUID purchaseId,
            String merchant,
            int installmentNumber,
            int installments,
            int amountCents,
            Instant purchasedAt,
            UUID catalogId,
            String itemName,
            long anticipatedCents) {}

    public record Invoice(
            String month,
            LocalDate closingDate,
            LocalDate dueDate,
            long totalCents,
            long paidCents,
            long remainingCents,
            String status,
            List<PurchaseLine> purchases,
            long discountCents) {}

    public record AnticipationLine(
            UUID purchaseId,
            int installmentNumber,
            int installments,
            String merchant,
            String itemName,
            String month,
            int nominalCents,
            int discountCents,
            int amountCents) {}

    public record AnticipationOptions(
            int availableInstallments, int maxInstallments, int discountRateBps) {}

    public record AnticipationQuote(
            UUID quoteId,
            int installments,
            int nominalCents,
            int discountCents,
            int amountCents,
            Instant expiresAt,
            List<AnticipationLine> lines,
            boolean simulated) {}

    public record AnticipationPayment(
            UUID quoteId,
            int installments,
            int nominalCents,
            int discountCents,
            int amountCents,
            Transaction transaction) {}

    public record InvoicePayment(String month, int amountCents, Transaction transaction) {}

    public record Quote(
            UUID quoteId,
            int principalCents,
            int months,
            int rateBps,
            int installmentCents,
            int totalCents,
            int totalInterestCents,
            Instant expiresAt,
            boolean simulated) {}

    public record Installment(
            int number, LocalDate dueDate, int amountCents, String status, LocalDate paidOn) {}

    public record Loan(
            UUID loanId,
            UUID quoteId,
            int principalCents,
            int months,
            int rateBps,
            int installmentCents,
            int totalCents,
            long remainingCents,
            String status,
            Instant contractedAt,
            List<Installment> installments) {}

    public record LoanPayment(
            UUID loanId, int installment, int amountCents, Transaction transaction) {}
}
