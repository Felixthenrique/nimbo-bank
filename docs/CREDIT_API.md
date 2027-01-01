# Nimbo — credit module API contract

The `credit` module is an educational simulator. It has no real payment card, card network, acquiring bank, external credit bureau, IOF tax, fees, or real-money transfers. Monetary amounts are integer cents; monthly interest rates are expressed in basis points (300 = 3% per month). Dates use ISO 8601. Billing cycles use America/Sao_Paulo.

## Security and retries

All routes use the `/accounts/{accountId}/credit` prefix. The same account-owner session and CSRF token used by the Pix routes are required. For mutating POST requests, include `Idempotency-Key: <UUID>` and, except for loan and card anticipation quotes, `X-Nimbo-Authorization: <token>`. The protected card-details lookup does not use idempotency. A successful CARD_ISSUE or CARD_DETAILS confirmation opens a fixed five-minute account-and-login-session-bound viewing window; subsequent reads in that window need no movement token. The window does not authorize purchases, repayments, locking, or loans. The details endpoint and access-status lookup return `Cache-Control: no-store`. Do not persist revealed card details in the browser.

Issue a token through `POST /accounts/{accountId}/security/authorizations` with the PIN and `operation`, or use the existing WebAuthn flow with the same intent. The operation is typed rather than an arbitrary string: its type, amount, target, and other parameters are bound to the authorization. Retrying the same mutation with the same UUID returns the original result without another charge; reusing that key with different data returns 409. A failed operation without a saved result may require a new confirmation. After receiving a replayed result, refresh the read endpoints to obtain current state.

## Read endpoints

| Method and relative path | Main JSON response |
| --- | --- |
| GET (base path without trailing slash) | Profile |
| GET `/card` | Card |
| GET `/card/invoices` | Invoice[] |
| GET `/card/anticipation` | {availableInstallments,maxInstallments,discountRateBps} |
| GET `/card/access` | {expiresAt,remainingSeconds}; null and 0 when expired |
| GET `/card/catalog?exclude=<UUID>` | CatalogItem (exclude is optional) |
| GET `/loans` | Loan[] |

**Profile**: `score` (0–1000), `riskTier` (LOW: >=750, MEDIUM: 550–749, HIGH: <550),
`simulatedIncomeCents`, `referenceBalanceCents`, `starterLimitCents`, `outstandingDebtCents`,
`monthlyCommitmentCents`, `monthlyCapacityCents`, `installmentBudgetCents`, `loanRateBps`,
`maximumLoan12MonthsCents`, `overdue`, `paidOnTime`, `paidLate`.

**Card**: `issued`, `holderName`, `totalLimitCents`, `availableLimitCents`, `usedLimitCents`,
`maskedNumber`, `blocked` (voluntary lock or overdue debt), `locked` (voluntary lock),
`closingDate`, `dueDate`, `currentInvoiceCents`. Before issuance, `availableLimitCents`, `usedLimitCents`, and `maskedNumber` are null; `totalLimitCents` is the initial offer.

**CatalogItem**: catalogId (UUID), itemName, merchant, category, story, amountCents, maxInstallments.
The read-only catalog contains fictitious situations priced from small everyday purchases to electronics and travel. Draws are filtered against the current available card limit; if only one item fits, it may repeat even with an exclusion. If none fits, the API returns CREDIT_CATALOG_UNAVAILABLE.
An optional exclude UUID avoids returning the immediately previous item. Its selection does not reserve credit or write a movement.

**Invoice**: `month` (YYYY-MM), `closingDate`, `dueDate`, `totalCents`, `paidCents`,
`remainingCents`, `discountCents`, `status` (OPEN, CLOSED, PAID, OVERDUE), `purchases` (items with `purchaseId`,
`merchant`, `installmentNumber`, `installments`, `amountCents`, `purchasedAt`, `anticipatedCents`). The invoice paidCents is nominal settled debt; paidCents minus discountCents is the actual cash paid.

**Loan**: `loanId`, `quoteId`, `principalCents`, `months`, `rateBps`, `installmentCents`,
`totalCents`, `remainingCents`, `status` (ACTIVE, PAID, OVERDUE), `contractedAt`,
`installments` (items with `number`, `dueDate`, `amountCents`, `status` (PENDING, OVERDUE, PAID), `paidOn`).

## Query efficiency

Invoice and loan lists fetch the parent records and their related rows in at most two account-scoped JDBC queries. The profile reads invoice totals and loan installments in two credit-data queries; card summaries reuse the invoice totals instead of querying them twice. Groups are assembled using maps, so the number of queries does not grow with the number of invoices or loans. Processing the returned rows still scales with their count. Purchase and loan installments are inserted using JDBC batches in the existing account transaction.

A regression test in `CreditApiTest` checks these query counts against real PostgreSQL with 12 invoice months and two loans, and verifies that the returned JSON matches the authenticated API. The existing authorization, account isolation, row locks, and idempotency rules are unchanged.

## Mutations

All return HTTP 200 with the corresponding JSON response. Examples are fictitious. Omitted fields are not required in the authorization intent.

| Relative POST path | JSON body | Authorization `operation` | Response |
| --- | --- | --- | --- |
| `/card` | {} or no body | {"type":"CARD_ISSUE"} | Card |
| `/card/details` | {} or no body | {"type":"CARD_DETAILS"} when recent access is unavailable | {holderName,cardNumber,cvv,expiration,simulated,accessExpiresAt,accessRemainingSeconds}; NIMBO-DEMO number and SIM code are not real PAN/CVV values |
| `/card/lock` | {"locked":true} | {"type":"CARD_LOCK"} | Card |
| `/card/lock` | {"locked":false} | {"type":"CARD_UNLOCK"} | Card |
| `/card/purchases` | {"amountCents":12000,"merchant":"Loja","installments":3} | {"type":"CARD_PURCHASE","amountCents":12000,"description":"Loja","installments":3} | {purchaseId,merchant,amountCents,installments,purchasedAt} |
| `/card/invoices/2027-01/payments` | {"amountCents":4000} | {"type":"CARD_PAYMENT","amountCents":4000,"description":"2027-01"} | {month,amountCents,transaction} |
| `/card/anticipation/quote` | {"installments":2} | no movement authorization required | {quoteId,installments,nominalCents,discountCents,amountCents,expiresAt,lines,simulated} |
| `/card/anticipation/payments` | {"quoteId":"<UUID>","amountCents":5880} | {"type":"CARD_ANTICIPATION","amountCents":5880,"toAccountId":"<quoteId>"} | {quoteId,installments,nominalCents,discountCents,amountCents,transaction} |
| `/loans/quote` | {"principalCents":40000,"months":12} | no movement authorization required | {quoteId,principalCents,months,rateBps,installmentCents,totalCents,totalInterestCents,expiresAt,simulated} |
| `/loans` | {"quoteId":"<UUID>","principalCents":40000} | {"type":"LOAN_CONTRACT","amountCents":40000,"toAccountId":"<quoteId>"} | Loan |
| `/loans/{loanId}/installments/1/payments` | {"amountCents":<installment amount>} | {"type":"LOAN_REPAYMENT","amountCents":<installment amount>,"toAccountId":"<loanId>","installments":1} | {loanId,installment,amountCents,transaction} |

Catalog purchases bind catalogId to the confirmation intent through toAccountId. The server checks the original merchant, price, and installment cap from PostgreSQL; an incorrect or missing catalog identifier cannot replay a catalog-bound token. Legacy non-catalog test purchases remain available.

The card expiration is formatted as YYYY-MM and must never be submitted to a payment gateway. New statement entry types are LOAN_DISBURSEMENT (credit), LOAN_REPAYMENT, CARD_PAYMENT and CARD_ANTICIPATION (debits). The remaining Transaction properties are unchanged.

Business errors return `application/problem+json`: CREDIT_INVALID_REQUEST (400), CREDIT_NOT_FOUND (404), CREDIT_CONFLICT (409), CREDIT_DECLINED (422). Authorization uses the existing Security/Auth error codes. Insufficient funds during repayment return INSUFFICIENT_FUNDS (422).

## Simulation policy

Accounts start at a neutral score of 600. The reference balance is exclusively the immutable INITIAL_BALANCE entry. Older accounts without that entry receive the conservative BRL 500 reference without changing the actual balance. Monthly income and initial credit limit are linearly interpolated from the following points (opening balance / simulated income / card limit, in BRL): 500 / 1,500 / 200; 5,000 / 3,000 / 1,500; 15,000 / 6,000 / 3,000; 30,000 / 10,000 / 5,000. Pix transfers, deposits, and loan disbursements never count as simulated income.

Initial card limits and maximum loan offers are rounded down to whole BRL 100 increments; actual balances, installments, and outstanding commitments remain exact. Legacy card limits are rounded only when the existing obligations fit.

Monthly borrowing capacity is 25% of simulated income minus the highest sum of outstanding card and loan installments for any month. An additional principal cap equals 150% of opening capital less outstanding obligations. Overdue debt blocks new credit. Score improves with on-time closed invoices and scheduled installments, and decreases with late payments and excessive commitments. Monthly interest is 2%, 3%, or 5% based on risk. Terms range from three to 24 months, with principals between BRL 100 and 45,000, subject to eligibility. A quote expires in ten minutes; creditworthiness is checked again when contracting the loan. The Price method creates fixed installments rounded up to the nearest cent, with no additional charges and a total exactly equal to installment amount times term.

A card purchase reserves its full amount against the credit limit. Installments preserve the total to the cent. The billing cycle closes on the 20th and payment is due on the 5th. Partial or full payment frees available limit proportionally; purchases after closing enter the following invoice. Overdue status is calculated when requested rather than by a scheduled job. It blocks new card purchases and new credit until repayment. Card and loan payments are manual account-balance debits with atomic ledger entries. Loan installments are paid in full and in order. This version has no automatic debit, late fees or revolving interest, renegotiation, limit-increase review, commercial purchases, refunds, or minimum-payment feature.

### Card installment anticipation

The optional educational early-payment discount is 1% per billing month advanced, rounded down to cents per installment (never more than 99%). The current invoice and past invoices are not included. Quotes select the requested number (1–24) of eligible unpaid future installments by farthest due month first, with a deterministic ordering for ties. Ordinary payments are attributed oldest-purchase-first within each invoice, and only the remaining unpaid installment balance is offered. Each quote contains the exact purchase ID, installment number, month, nominal amount, discount, and amount to debit. The quote expires after ten minutes and is bound to the account and a dedicated movement authorization; a card-purchase or viewing authorization cannot pay it. Under the account lock, the server validates the same selection and amounts again to reject stale quotes, records the nominal settlement and its discount, debits the discounted amount once, and restores the full nominal value to the available card limit. It leaves the normal invoice-payment flow unchanged. No external payment or real-money discount is offered.

### Recent simulated purchases

After verifying the PIN for a catalog card purchase, this login session has a fixed five-minute confirmation window for further catalog purchases. POST `/accounts/{accountId}/security/purchase-authorizations` (body: `{operation: {type: "CARD_PURCHASE", amountCents, description, installments, toAccountId}}`) returns a single-use token with method `RECENT_PURCHASE`, bound to the exact operation and capped at the original window expiry. Every request still requires the owner session and CSRF. The window does not extend on use; a PIN change, lock, logout, or login invalidates it. Other operations keep their original independent authorization.
