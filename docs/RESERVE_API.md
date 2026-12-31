# Nimbo Reserve API

The reserve is an internal balance partition, not an investment. It earns no interest and has no external provider.

- `GET /accounts/{accountId}/reserve` returns `{ availableCents, reservedCents }`.
- `POST /accounts/{accountId}/reserve/saves` moves `{ amountCents }` from the available balance into reserve.
- `POST /accounts/{accountId}/reserve/redemptions` moves the same amount back to available balance.

Both mutations require the account-owning session, CSRF header, UUID `Idempotency-Key`, and single-use `X-Nimbo-Authorization` bound to the exact amount and `RESERVE_SAVE` or `RESERVE_REDEEM` intent. Responses contain the standard signed-direction ledger transaction (positive amount, type, available balance after movement). The existing movement status endpoint resolves a lost response without further debit. Retrying the same key and intent returns the original receipt; a different intent is rejected.

The account row lock serializes reserve operations with Pix, transfers and credit repayments. Both balances and the ledger entry change in one database transaction; validation rejects nonpositive amounts, insufficient source balance, and destination overflow. V13 adds a zero-initialized reserve column and allows the two new ledger types; existing balance and history are unchanged. Reserved funds do not contribute to available spending balance, and reserve transfers do not change the opening-balance reference or increase credit score.

Temporary demo accounts use the same owner and absolute-expiry policy as the rest of the API. No reserve money can be sent directly to another account.
