package com.nimbo.credit;

import java.util.List;
import java.util.UUID;

import com.nimbo.account.MovementIdempotency;
import com.nimbo.credit.CreditModels.*;
import com.nimbo.security.MovementAuthorizations;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** O Spring Security exige uma sessão dona de cada conta; não há endpoints de crédito externo. */
@RestController
@RequestMapping("/accounts/{accountId}/credit")
class CreditController {
    private final CreditService credits;
    CreditController(CreditService credits) { this.credits=credits; }

    @GetMapping
    Profile profile(@PathVariable UUID accountId) { return credits.profile(accountId); }
    @GetMapping("/card")
    Card card(@PathVariable UUID accountId) { return credits.card(accountId); }
    @PostMapping("/card")
    Card issue(@PathVariable UUID accountId,
               @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key,
               @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return credits.issueCard(accountId,key,token);
    }
    record LockRequest(Boolean locked) {}
    @PostMapping("/card/lock")
    Card lock(@PathVariable UUID accountId,@RequestBody LockRequest request,
              @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key,
              @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return credits.lockCard(accountId,request.locked(),key,token);
    }
    @PostMapping("/card/details")
    ResponseEntity<CardDetails> details(@PathVariable UUID accountId,
               @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(credits.details(accountId,token));
    }
    record PurchaseRequest(Integer amountCents,String merchant,Integer installments) {}
    @PostMapping("/card/purchases")
    CardPurchase purchase(@PathVariable UUID accountId,@RequestBody PurchaseRequest request,
               @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key,
               @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return credits.purchase(accountId,key,token,request.amountCents(),request.merchant(),request.installments());
    }
    @GetMapping("/card/invoices")
    List<Invoice> invoices(@PathVariable UUID accountId) { return credits.invoices(accountId); }
    record PaymentRequest(Integer amountCents) {}
    @PostMapping("/card/invoices/{month}/payments")
    InvoicePayment payInvoice(@PathVariable UUID accountId,@PathVariable String month,@RequestBody PaymentRequest request,
               @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key,
               @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return credits.payInvoice(accountId,month,request.amountCents(),key,token);
    }
    record QuoteRequest(Integer principalCents,Integer months) {}
    @PostMapping("/loans/quote")
    Quote quote(@PathVariable UUID accountId,@RequestBody QuoteRequest request,
               @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key) {
        return credits.quote(accountId,request.principalCents(),request.months(),key);
    }
    record LoanRequest(UUID quoteId,Integer principalCents) {}
    @PostMapping("/loans")
    Loan contract(@PathVariable UUID accountId,@RequestBody LoanRequest request,
               @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key,
               @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return credits.contract(accountId,request.quoteId(),request.principalCents(),key,token);
    }
    @GetMapping("/loans")
    List<Loan> loans(@PathVariable UUID accountId) { return credits.loans(accountId); }
    @PostMapping("/loans/{loanId}/installments/{number}/payments")
    LoanPayment payLoan(@PathVariable UUID accountId,@PathVariable UUID loanId,@PathVariable int number,
               @RequestBody PaymentRequest request,
               @RequestHeader(value=MovementIdempotency.HEADER,required=false) String key,
               @RequestHeader(value=MovementAuthorizations.HEADER,required=false) String token) {
        return credits.payLoan(accountId,loanId,number,request.amountCents(),key,token);
    }
}
