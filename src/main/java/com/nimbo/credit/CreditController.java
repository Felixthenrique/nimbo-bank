package com.nimbo.credit;

import com.nimbo.account.MovementIdempotency;
import com.nimbo.credit.CreditModels.*;
import com.nimbo.security.MovementAuthorizations;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Spring Security requires a session that owns the path account; there are no external credit
 * endpoints.
 */
@RestController
@RequestMapping("/accounts/{accountId}/credit")
class CreditController {
    private final CreditService credits;

    CreditController(CreditService credits) {
        this.credits = credits;
    }

    @GetMapping
    Profile profile(@PathVariable UUID accountId) {
        return credits.profile(accountId);
    }

    @GetMapping("/card")
    Card card(@PathVariable UUID accountId) {
        return credits.card(accountId);
    }

    @PostMapping("/card")
    Card issue(
            @PathVariable UUID accountId,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.issueCard(accountId, key, token);
    }

    record LockRequest(Boolean locked) {}

    @PostMapping("/card/lock")
    Card lock(
            @PathVariable UUID accountId,
            @RequestBody LockRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.lockCard(accountId, request.locked(), key, token);
    }

    @GetMapping("/card/access")
    ResponseEntity<CardAccessStatus> access(@PathVariable UUID accountId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(credits.cardAccess(accountId));
    }

    @PostMapping("/card/details")
    ResponseEntity<CardDetails> details(
            @PathVariable UUID accountId,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(credits.details(accountId, token));
    }

    @GetMapping("/card/catalog")
    ResponseEntity<CatalogItem> randomCatalogItem(
            @PathVariable UUID accountId,
            @RequestParam(value = "exclude", required = false) UUID exclude) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(credits.randomCatalogItem(accountId, exclude));
    }

    record PurchaseRequest(
            Integer amountCents, String merchant, Integer installments, UUID catalogId) {}

    @PostMapping("/card/purchases")
    CardPurchase purchase(
            @PathVariable UUID accountId,
            @RequestBody PurchaseRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.purchase(
                accountId,
                key,
                token,
                request.amountCents(),
                request.merchant(),
                request.installments(),
                request.catalogId());
    }

    @GetMapping("/card/anticipation")
    AnticipationOptions anticipation(@PathVariable UUID accountId) {
        return credits.anticipationOptions(accountId);
    }

    record AnticipationQuoteRequest(Integer installments) {}

    @PostMapping("/card/anticipation/quote")
    AnticipationQuote anticipationQuote(
            @PathVariable UUID accountId,
            @RequestBody AnticipationQuoteRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key) {
        return credits.quoteAnticipation(accountId, request.installments(), key);
    }

    record AnticipationPaymentRequest(UUID quoteId, Integer amountCents) {}

    @PostMapping("/card/anticipation/payments")
    AnticipationPayment anticipationPayment(
            @PathVariable UUID accountId,
            @RequestBody AnticipationPaymentRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.payAnticipation(
                accountId, request.quoteId(), request.amountCents(), key, token);
    }

    @GetMapping("/card/invoices")
    List<Invoice> invoices(@PathVariable UUID accountId) {
        return credits.invoices(accountId);
    }

    record PaymentRequest(Integer amountCents) {}

    @PostMapping("/card/invoices/{month}/payments")
    InvoicePayment payInvoice(
            @PathVariable UUID accountId,
            @PathVariable String month,
            @RequestBody PaymentRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.payInvoice(accountId, month, request.amountCents(), key, token);
    }

    record QuoteRequest(Integer principalCents, Integer months) {}

    @PostMapping("/loans/quote")
    Quote quote(
            @PathVariable UUID accountId,
            @RequestBody QuoteRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key) {
        return credits.quote(accountId, request.principalCents(), request.months(), key);
    }

    record LoanRequest(UUID quoteId, Integer principalCents) {}

    @PostMapping("/loans")
    Loan contract(
            @PathVariable UUID accountId,
            @RequestBody LoanRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.contract(accountId, request.quoteId(), request.principalCents(), key, token);
    }

    @GetMapping("/loans")
    List<Loan> loans(@PathVariable UUID accountId) {
        return credits.loans(accountId);
    }

    @PostMapping("/loans/{loanId}/installments/{number}/payments")
    LoanPayment payLoan(
            @PathVariable UUID accountId,
            @PathVariable UUID loanId,
            @PathVariable int number,
            @RequestBody PaymentRequest request,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return credits.payLoan(accountId, loanId, number, request.amountCents(), key, token);
    }
}
