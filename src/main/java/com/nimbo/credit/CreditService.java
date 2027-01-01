package com.nimbo.credit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.account.AccountService;
import com.nimbo.account.Transaction;
import com.nimbo.account.TransactionType;
import com.nimbo.credit.CreditModels.*;
import com.nimbo.credit.CreditStore.*;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MovementIntent;
import com.nimbo.security.MovementIntent.Kind;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Simulated credit: all operations on an account share its row lock and statement transaction. */
@Service
public class CreditService {
    private final AccountService accounts;
    private final CreditStore store;
    private final MovementAuthorizations authorizations;
    private final ObjectMapper json;
    private final Clock clock;
    private final RecentCardAccess cardAccess;
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    CreditService(
            AccountService accounts,
            CreditStore store,
            MovementAuthorizations authorizations,
            ObjectMapper json,
            Clock clock,
            RecentCardAccess cardAccess) {
        this.accounts = accounts;
        this.store = store;
        this.authorizations = authorizations;
        this.json = json;
        this.clock = clock;
        this.cardAccess = cardAccess;
    }

    @Transactional
    public Profile profile(UUID account) {
        accounts.lockForRelatedChanges(account);
        return assess(account);
    }

    /**
     * The reference balance comes from opening history and never changes with Pix transfers,
     * deposits, or loans.
     */
    private Profile assess(UUID account) {
        return assess(account, store.invoices(account));
    }

    private Profile assess(UUID account, List<InvoiceTotals> invoices) {
        int basis = CreditPolicy.referenceBalance(accounts.openingBalanceCents(account));
        int income = CreditPolicy.income(basis);
        long outstanding = 0, onTime = 0, late = 0;
        boolean overdue = false;
        LocalDate day = today();
        Map<YearMonth, Long> commitment = new HashMap<>();
        for (InvoiceTotals invoice : invoices) {
            long remaining = invoice.total() - invoice.paid();
            if (remaining > 0) {
                outstanding += remaining;
                if (day.isAfter(due(invoice.month()))) overdue = true;
                commitment.merge(YearMonth.from(invoice.month()), remaining, Long::sum);
            } else if (invoice.lastPaid() != null && !day.isBefore(closing(invoice.month()))) {
                if (invoice.lastPaid().isAfter(due(invoice.month()))) late++;
                else onTime++;
            }
        }
        for (List<StoredInstallment> installments : store.installmentsByLoan(account).values()) {
            for (StoredInstallment row : installments) {
                if (row.paidOn() == null) {
                    outstanding += row.amount();
                    if (day.isAfter(row.due())) overdue = true;
                    commitment.merge(YearMonth.from(row.due()), (long) row.amount(), Long::sum);
                } else if (!day.isBefore(row.due())) {
                    if (row.paidOn().isAfter(row.due())) late++;
                    else onTime++;
                }
            }
        }
        // Use the largest monthly outstanding commitment to avoid granting credit that overloads a
        // future invoice.
        long monthly = commitment.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        int capacity = income / 4;
        int budget = overdue ? 0 : (int) Math.max(0, capacity - monthly);
        int rawScore = CreditPolicy.score(onTime, late, overdue);
        // Penalize payment burden without treating the current balance or transfers as income.
        int utilizationPenalty =
                (int)
                        Math.min(
                                100L,
                                Math.max(0L, monthly - capacity / 2) * 100 / Math.max(1, capacity));
        int score = Math.max(0, rawScore - utilizationPenalty);
        int rate = CreditPolicy.rateBps(score);
        int principalCap = (int) Math.max(0, (long) basis * 3 / 2 - outstanding);
        int max =
                CreditPolicy.roundedLimit(
                        CreditPolicy.maxPrincipal(budget, 12, rate, principalCap));
        return new Profile(
                score,
                CreditPolicy.tier(score),
                income,
                basis,
                CreditPolicy.starterLimit(basis),
                outstanding,
                monthly,
                capacity,
                budget,
                rate,
                max,
                overdue,
                onTime,
                late);
    }

    @Transactional
    public Card card(UUID account) {
        accounts.lockForRelatedChanges(account);
        return cardView(account);
    }

    @Transactional
    public Card issueCard(UUID account, String key, String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent =
                MovementIntent.credit(account, Kind.CARD_ISSUE, null, null, null, null);
        return once(
                account,
                key,
                intent,
                Card.class,
                () -> {
                    String verifiedScope = authorizations.consume(token, intent);
                    if (store.card(account) != null)
                        throw CreditException.conflict("Card already issued.");
                    Profile profile = assess(account);
                    if (profile.overdue())
                        throw CreditException.denied("Settle overdue debts first.");
                    store.issue(account, UUID.randomUUID(), now(), profile.starterLimitCents());
                    // Only a newly executed, verified issuance grants recent access; an idempotent
                    // replay does not.
                    cardAccess.grant(account, verifiedScope);
                    return cardView(account);
                });
    }

    private Card cardView(UUID account) {
        StoredCard card = store.card(account);
        LocalDate month = purchaseMonth(today());
        List<InvoiceTotals> invoices = store.invoices(account);
        Profile profile = assess(account, invoices);
        if (card == null)
            return new Card(
                    false,
                    accounts.holderName(account),
                    profile.starterLimitCents(),
                    null,
                    null,
                    null,
                    profile.overdue(),
                    false,
                    closing(month),
                    due(month),
                    0);
        int used = Math.toIntExact(invoices.stream().mapToLong(i -> i.total() - i.paid()).sum());
        int current =
                Math.toIntExact(
                        invoices.stream()
                                .filter(i -> i.month().equals(month))
                                .mapToLong(i -> i.total() - i.paid())
                                .sum());
        return new Card(
                true,
                accounts.holderName(account),
                card.limit(),
                Math.max(0, card.limit() - used),
                used,
                "NIMBO •••• " + lastFour(card.id()),
                profile.overdue() || card.locked(),
                card.locked(),
                closing(month),
                due(month),
                current);
    }

    @Transactional
    public Card lockCard(UUID account, Boolean locked, String key, String token) {
        accounts.lockForRelatedChanges(account);
        if (locked == null)
            throw CreditException.invalid("Specify whether the card should be locked.");
        MovementIntent intent =
                MovementIntent.credit(
                        account,
                        locked ? Kind.CARD_LOCK : Kind.CARD_UNLOCK,
                        null,
                        null,
                        null,
                        null);
        return once(
                account,
                key,
                intent,
                Card.class,
                () -> {
                    authorizations.consume(token, intent);
                    requireCard(account);
                    store.lockCard(account, locked);
                    return cardView(account);
                });
    }

    public CardAccessStatus cardAccess(UUID account) {
        return cardAccess.status(account);
    }

    @Transactional
    public CardDetails details(UUID account, String token) {
        accounts.lockForRelatedChanges(account);
        StoredCard card = requireCard(account);
        CardAccessStatus access = cardAccess.status(account);
        if (token != null && !token.isBlank()) {
            // A supplied token is always validated; an invalid token cannot fall back to recent
            // access.
            String verifiedScope =
                    authorizations.consume(
                            token,
                            MovementIntent.credit(
                                    account, Kind.CARD_DETAILS, null, null, null, null));
            access = cardAccess.grant(account, verifiedScope);
        } else if (access.remainingSeconds() == 0) {
            authorizations.consume(
                    null,
                    MovementIntent.credit(account, Kind.CARD_DETAILS, null, null, null, null));
        }
        if (access.remainingSeconds() == 0) {
            authorizations.consume(
                    null,
                    MovementIntent.credit(account, Kind.CARD_DETAILS, null, null, null, null));
        }
        // The identifier and security code are fictional, not usable on a commercial payment
        // network.
        // A PIN/device confirmation opens a fixed five-minute viewing window, never a movement
        // permission.
        String expiry =
                YearMonth.from(LocalDate.ofInstant(card.issuedAt(), ZONE)).plusYears(5).toString();
        return new CardDetails(
                accounts.holderName(account),
                "NIMBO-DEMO-" + lastFour(card.id()),
                "SIM",
                expiry,
                true,
                access.expiresAt(),
                access.remainingSeconds());
    }

    @Transactional(readOnly = true)
    public CatalogItem randomCatalogItem(UUID account, UUID exclude) {
        Card card = cardView(account);
        if (!card.issued()) throw CreditException.missing("Card not issued.");
        if (card.blocked())
            throw CreditException.denied("Card is locked or there is overdue debt.");
        CatalogItem item = store.randomCatalogItem(exclude, card.availableLimitCents());
        if (item == null) throw CreditException.catalogUnavailable();
        return item;
    }

    @Transactional
    public CardPurchase purchase(
            UUID account,
            String key,
            String token,
            Integer amount,
            String merchant,
            Integer installments,
            UUID catalogId) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent =
                MovementIntent.credit(
                        account, Kind.CARD_PURCHASE, amount, catalogId, merchant, installments);
        if (intent.amountCents() < installments)
            throw CreditException.invalid("Each installment must be at least one cent.");
        return once(
                account,
                key,
                intent,
                CardPurchase.class,
                () -> {
                    authorizations.consume(token, intent);
                    Card card = cardView(account);
                    requireCard(account);
                    if (card.blocked())
                        throw CreditException.denied("Card is locked or there is overdue debt.");
                    if (intent.amountCents() > card.availableLimitCents())
                        throw CreditException.denied("Insufficient card limit.");
                    CatalogItem item = catalogId == null ? null : store.catalogItem(catalogId);
                    if (catalogId != null
                            && (item == null
                                    || item.amountCents() != intent.amountCents()
                                    || !item.merchant().equals(merchant.strip())
                                    || installments > item.maxInstallments())) {
                        throw CreditException.invalid(
                                "Catalog purchase amount, merchant or installment count does not"
                                    + " match.");
                    }
                    CardPurchase purchase =
                            new CardPurchase(
                                    UUID.randomUUID(),
                                    merchant.strip(),
                                    intent.amountCents(),
                                    installments,
                                    now(),
                                    catalogId,
                                    item == null ? null : item.itemName());
                    store.addPurchase(account, purchase, purchaseMonth(today()));
                    return purchase;
                });
    }

    @Transactional
    public List<Invoice> invoices(UUID account) {
        accounts.lockForRelatedChanges(account);
        List<InvoiceTotals> totals = store.invoices(account);
        if (totals.isEmpty()) return List.of();
        Map<LocalDate, List<PurchaseLine>> purchases = store.purchasesByMonth(account);
        return totals.stream()
                .map(i -> invoice(i, purchases.getOrDefault(i.month(), List.of())))
                .toList();
    }

    private Invoice invoice(InvoiceTotals row, List<PurchaseLine> purchases) {
        long remaining = row.total() - row.paid();
        LocalDate day = today();
        LocalDate close = closing(row.month()), due = due(row.month());
        // Early payments during an open billing cycle do not prevent subsequent purchases from
        // entering the same invoice.
        String status =
                remaining == 0
                        ? "PAID"
                        : day.isAfter(due) ? "OVERDUE" : day.isBefore(close) ? "OPEN" : "CLOSED";
        return new Invoice(
                YearMonth.from(row.month()).toString(),
                close,
                due,
                row.total(),
                row.paid(),
                remaining,
                status,
                List.copyOf(purchases),
                row.discount());
    }

    @Transactional
    public InvoicePayment payInvoice(
            UUID account, String month, Integer amount, String key, String token) {
        accounts.lockForRelatedChanges(account);
        LocalDate wanted = month(month);
        MovementIntent intent =
                MovementIntent.credit(account, Kind.CARD_PAYMENT, amount, null, month, null);
        return once(
                account,
                key,
                intent,
                InvoicePayment.class,
                () -> {
                    authorizations.consume(token, intent);
                    requireCard(account);
                    InvoiceTotals invoice =
                            store.invoices(account).stream()
                                    .filter(i -> i.month().equals(wanted))
                                    .findFirst()
                                    .orElseThrow(
                                            () -> CreditException.missing("Invoice not found."));
                    if (intent.amountCents() > invoice.total() - invoice.paid())
                        throw CreditException.denied("Payment exceeds invoice balance.");
                    Transaction payment =
                            accounts.creditMovement(
                                    account,
                                    TransactionType.CARD_PAYMENT,
                                    intent.amountCents(),
                                    "Fatura Nimbo " + month);
                    store.invoicePayment(
                            account,
                            wanted,
                            intent.amountCents(),
                            today(),
                            payment.transactionId());
                    // A legacy limit that could not be rounded because of outstanding debt can be
                    // rounded after repayment.
                    StoredCard old = requireCard(account);
                    int rounded = CreditPolicy.roundedLimit(old.limit());
                    if (rounded > 0
                            && rounded < old.limit()
                            && store.invoices(account).stream()
                                            .mapToLong(i -> i.total() - i.paid())
                                            .sum()
                                    <= rounded) {
                        store.updateLimit(account, rounded);
                    }
                    return new InvoicePayment(month, intent.amountCents(), payment);
                });
    }

    private static final int ANTICIPATION_RATE_BPS = 100;
    private static final int MAX_ANTICIPATION_INSTALLMENTS = 24;

    @Transactional
    public AnticipationOptions anticipationOptions(UUID account) {
        accounts.lockForRelatedChanges(account);
        requireCard(account);
        int count = store.anticipationCandidates(account, purchaseMonth(today())).size();
        return new AnticipationOptions(
                count, Math.min(count, MAX_ANTICIPATION_INSTALLMENTS), ANTICIPATION_RATE_BPS);
    }

    private List<AnticipationLine> anticipationLines(UUID account, int count) {
        LocalDate current = purchaseMonth(today());
        List<AnticipationCandidate> candidates = store.anticipationCandidates(account, current);
        if (count > candidates.size())
            throw CreditException.conflict("Future installments changed. Simulate again.");
        return candidates.stream()
                .limit(count)
                .map(
                        row -> {
                            long months = ChronoUnit.MONTHS.between(current, row.dueMonth());
                            // Simulated, linear 1% per billing month, floor cents. Never extinguish
                            // debt for zero cash.
                            long discount =
                                    Math.min(
                                            row.remaining() - 1L,
                                            (long) row.remaining()
                                                    * Math.min(
                                                            9900L, months * ANTICIPATION_RATE_BPS)
                                                    / 10_000);
                            return new AnticipationLine(
                                    row.purchaseId(),
                                    row.number(),
                                    row.installments(),
                                    row.merchant(),
                                    row.itemName(),
                                    YearMonth.from(row.dueMonth()).toString(),
                                    row.remaining(),
                                    (int) discount,
                                    row.remaining() - (int) discount);
                        })
                .toList();
    }

    private record AnticipationQuoteRequest(String type, int installments) {}

    @Transactional
    public AnticipationQuote quoteAnticipation(UUID account, Integer count, String key) {
        accounts.lockForRelatedChanges(account);
        requireCard(account);
        if (count == null || count < 1 || count > MAX_ANTICIPATION_INSTALLMENTS)
            throw CreditException.invalid("Choose between 1 and 24 future installments.");
        return once(
                account,
                key,
                new AnticipationQuoteRequest("CARD_ANTICIPATION_QUOTE", count),
                AnticipationQuote.class,
                () -> {
                    List<AnticipationLine> lines = anticipationLines(account, count);
                    int nominal = lines.stream().mapToInt(AnticipationLine::nominalCents).sum();
                    int discount = lines.stream().mapToInt(AnticipationLine::discountCents).sum();
                    AnticipationQuote quote =
                            new AnticipationQuote(
                                    UUID.randomUUID(),
                                    count,
                                    nominal,
                                    discount,
                                    nominal - discount,
                                    now().plusSeconds(600),
                                    lines,
                                    true);
                    try {
                        store.anticipationQuote(account, quote, json.writeValueAsString(quote));
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Cannot store anticipation quote.", e);
                    }
                    return quote;
                });
    }

    @Transactional
    public AnticipationPayment payAnticipation(
            UUID account, UUID quoteId, Integer amount, String key, String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent =
                MovementIntent.credit(account, Kind.CARD_ANTICIPATION, amount, quoteId, null, null);
        return once(
                account,
                key,
                intent,
                AnticipationPayment.class,
                () -> {
                    authorizations.consume(token, intent);
                    requireCard(account);
                    String saved = store.anticipationQuote(account, quoteId);
                    if (saved == null)
                        throw CreditException.missing("Anticipation quote not found.");
                    AnticipationQuote quote;
                    try {
                        quote = json.readValue(saved, AnticipationQuote.class);
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Cannot read anticipation quote.", e);
                    }
                    if (!now().isBefore(quote.expiresAt())
                            || intent.amountCents() != quote.amountCents()
                            || store.paidAnticipation(account, quoteId)
                            || !anticipationLines(account, quote.installments())
                                    .equals(quote.lines()))
                        throw CreditException.conflict(
                                "Anticipation quote expired or installments changed. Simulate"
                                    + " again.");
                    Transaction payment =
                            accounts.creditMovement(
                                    account,
                                    TransactionType.CARD_ANTICIPATION,
                                    quote.amountCents(),
                                    "Antecipacao de parcelas Nimbo");
                    store.settleAnticipation(account, quote, today(), payment.transactionId());
                    // Release the entire nominal debt, not just cash debited; normalize a legacy
                    // limit when possible.
                    StoredCard old = requireCard(account);
                    int rounded = CreditPolicy.roundedLimit(old.limit());
                    if (rounded > 0
                            && rounded < old.limit()
                            && store.invoices(account).stream()
                                            .mapToLong(i -> i.total() - i.paid())
                                            .sum()
                                    <= rounded) store.updateLimit(account, rounded);
                    return new AnticipationPayment(
                            quote.quoteId(),
                            quote.installments(),
                            quote.nominalCents(),
                            quote.discountCents(),
                            quote.amountCents(),
                            payment);
                });
    }

    private record QuoteRequest(String type, int principalCents, int months) {}

    @Transactional
    public Quote quote(UUID account, Integer principal, Integer months, String key) {
        accounts.lockForRelatedChanges(account);
        if (principal == null
                || principal < 10_000
                || principal > 4_500_000
                || months == null
                || months < 3
                || months > 24) {
            throw CreditException.invalid(
                    "Loan amount must be between 100 and 45000 BRL, term 3 to 24 months.");
        }
        return once(
                account,
                key,
                new QuoteRequest("LOAN_QUOTE", principal, months),
                Quote.class,
                () -> {
                    Profile profile = assess(account);
                    int installment =
                            CreditPolicy.installment(principal, months, profile.loanRateBps());
                    checkLoan(profile, principal, installment, months);
                    int total = Math.multiplyExact(installment, months);
                    Quote quote =
                            new Quote(
                                    UUID.randomUUID(),
                                    principal,
                                    months,
                                    profile.loanRateBps(),
                                    installment,
                                    total,
                                    total - principal,
                                    now().plusSeconds(600),
                                    true);
                    store.quote(account, quote);
                    return quote;
                });
    }

    @Transactional
    public Loan contract(UUID account, UUID quoteId, Integer principal, String key, String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent =
                MovementIntent.credit(account, Kind.LOAN_CONTRACT, principal, quoteId, null, null);
        return once(
                account,
                key,
                intent,
                Loan.class,
                () -> {
                    authorizations.consume(token, intent);
                    Quote quote = store.quote(account, quoteId);
                    if (quote == null) throw CreditException.missing("Quote not found.");
                    if (!now().isBefore(quote.expiresAt()))
                        throw CreditException.conflict("Quote expired. Simulate again.");
                    if (intent.amountCents() != quote.principalCents())
                        throw CreditException.conflict("Quote amount changed.");
                    if (store.contractedQuote(account, quoteId)) {
                        throw CreditException.conflict("Quote already contracted.");
                    }
                    Profile profile = assess(account);
                    if (profile.loanRateBps() != quote.rateBps())
                        throw CreditException.conflict(
                                "Credit conditions changed. Simulate again.");
                    checkLoan(
                            profile,
                            quote.principalCents(),
                            quote.installmentCents(),
                            quote.months());
                    UUID loanId = UUID.randomUUID();
                    Transaction disbursement =
                            accounts.creditMovement(
                                    account,
                                    TransactionType.LOAN_DISBURSEMENT,
                                    quote.principalCents(),
                                    "Emprestimo Nimbo");
                    store.contract(
                            account, loanId, quote, now(), today(), disbursement.transactionId());
                    return loanView(requireLoan(account, loanId), store.installments(loanId));
                });
    }

    @Transactional
    public List<Loan> loans(UUID account) {
        accounts.lockForRelatedChanges(account);
        List<StoredLoan> loans = store.loans(account);
        if (loans.isEmpty()) return List.of();
        Map<UUID, List<StoredInstallment>> installments = store.installmentsByLoan(account);
        return loans.stream()
                .map(l -> loanView(l, installments.getOrDefault(l.id(), List.of())))
                .toList();
    }

    @Transactional
    public LoanPayment payLoan(
            UUID account, UUID loanId, int number, Integer amount, String key, String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent =
                MovementIntent.credit(account, Kind.LOAN_REPAYMENT, amount, loanId, null, number);
        return once(
                account,
                key,
                intent,
                LoanPayment.class,
                () -> {
                    authorizations.consume(token, intent);
                    requireLoan(account, loanId);
                    StoredInstallment next =
                            store.installments(loanId).stream()
                                    .filter(i -> i.paidOn() == null)
                                    .findFirst()
                                    .orElseThrow(
                                            () -> CreditException.conflict("Loan is fully paid."));
                    if (next.number() != number)
                        throw CreditException.conflict(
                                "Pay the earliest unpaid installment first.");
                    if (next.amount() != intent.amountCents())
                        throw CreditException.invalid("Pay the full installment amount.");
                    Transaction payment =
                            accounts.creditMovement(
                                    account,
                                    TransactionType.LOAN_REPAYMENT,
                                    next.amount(),
                                    "Parcela de emprestimo Nimbo " + number);
                    store.loanPayment(loanId, number, today(), payment.transactionId());
                    return new LoanPayment(loanId, number, next.amount(), payment);
                });
    }

    private void checkLoan(Profile profile, int principal, int installment, int months) {
        int principalCap =
                (int)
                        Math.max(
                                0L,
                                (long) profile.referenceBalanceCents() * 3 / 2
                                        - profile.outstandingDebtCents());
        int eligible =
                CreditPolicy.roundedLimit(
                        CreditPolicy.maxPrincipal(
                                profile.installmentBudgetCents(),
                                months,
                                profile.loanRateBps(),
                                principalCap));
        if (profile.overdue()
                || principal > eligible
                || installment > profile.installmentBudgetCents()) {
            throw CreditException.denied(
                    "Loan exceeds available credit capacity or has overdue obligations.");
        }
    }

    private Loan loanView(StoredLoan row, List<StoredInstallment> installments) {
        LocalDate day = today();
        List<Installment> items = new ArrayList<>();
        long remaining = 0;
        boolean overdue = false;
        for (StoredInstallment item : installments) {
            String status = "PAID";
            if (item.paidOn() == null) {
                remaining += item.amount();
                status = day.isAfter(item.due()) ? "OVERDUE" : "PENDING";
                overdue |= status.equals("OVERDUE");
            }
            items.add(
                    new Installment(
                            item.number(), item.due(), item.amount(), status, item.paidOn()));
        }
        return new Loan(
                row.id(),
                row.quoteId(),
                row.principal(),
                row.months(),
                row.rate(),
                row.installment(),
                row.total(),
                remaining,
                remaining == 0 ? "PAID" : overdue ? "OVERDUE" : "ACTIVE",
                row.contractedAt(),
                List.copyOf(items));
    }

    private StoredLoan requireLoan(UUID account, UUID loan) {
        StoredLoan row = store.loan(account, loan);
        if (row == null) throw CreditException.missing("Loan not found.");
        return row;
    }

    private StoredCard requireCard(UUID account) {
        StoredCard card = store.card(account);
        if (card == null) throw CreditException.missing("Credit card not issued.");
        return card;
    }

    private String lastFour(UUID id) {
        return id.toString().substring(32).toUpperCase(java.util.Locale.ROOT);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }

    private static LocalDate purchaseMonth(LocalDate day) {
        return YearMonth.from(day).plusMonths(day.getDayOfMonth() < 20 ? 1 : 2).atDay(1);
    }

    private static LocalDate closing(LocalDate month) {
        return month.minusMonths(1).withDayOfMonth(20);
    }

    private static LocalDate due(LocalDate month) {
        return month.withDayOfMonth(5);
    }

    private static LocalDate month(String value) {
        try {
            if (value == null || !value.matches("[0-9]{4}-[0-9]{2}"))
                throw new IllegalArgumentException();
            return YearMonth.parse(value).atDay(1);
        } catch (RuntimeException bad) {
            throw CreditException.invalid("Invoice month must be YYYY-MM.");
        }
    }

    /**
     * The account lock is already held. Retrying the same operation never consumes another
     * authorization token.
     */
    private <T> T once(
            UUID account, String rawKey, Object intent, Class<T> resultClass, Supplier<T> execute) {
        UUID key;
        try {
            key = UUID.fromString(rawKey);
            if (!key.toString().equalsIgnoreCase(rawKey)) throw new IllegalArgumentException();
        } catch (RuntimeException bad) {
            throw CreditException.invalid("Send a UUID in the Idempotency-Key header.");
        }
        try {
            String hash =
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(
                                                    json.writeValueAsString(intent)
                                                            .getBytes(StandardCharsets.UTF_8)));
            Saved saved = store.saved(account, key);
            if (saved != null) {
                if (!saved.hash().equals(hash))
                    throw CreditException.conflict("Idempotency key is for a different operation.");
                return json.readValue(saved.response(), resultClass);
            }
            T result = execute.get();
            store.save(account, key, hash, json.writeValueAsString(result));
            return result;
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Credit idempotency serialization failed.", e);
        }
    }
}
