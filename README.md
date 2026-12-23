# Nimbo

Nimbo is a digital banking simulator built with Java 21 and Spring Boot. It reproduces the core of a bank account: opening accounts, depositing, withdrawing and transferring money between accounts, and showing a statement. Every operation is checked by the backend before any balance changes.

The backend MVP is runnable: the REST API below is implemented and covered by tests. A local web interface in React and TypeScript ([`frontend/`](#web-interface)) consumes this API. It is a simulator: no real money and no real credentials are involved.

For a guided tour of the code (design decisions, concurrency, likely interview questions), see [`docs/WALKTHROUGH.md`](docs/WALKTHROUGH.md).

## How it works

Each account receives a unique `UUID` when it is created and keeps its balance in integer cents (`10_000` = R$ 100,00). Using whole numbers instead of `double` avoids the rounding errors that floating point causes with money.

- **`Account`** owns the business rules and its own statement. Deposits, withdrawals and transfers reject zero or negative amounts, a withdrawal or transfer larger than the balance is refused, a transfer to the same account is refused, and no balance may go above `Integer.MAX_VALUE` cents (overflow protection).
- **Atomicity.** Every operation validates everything first and only then changes state, so a refused operation leaves balances and history untouched. A transfer checks *both* sides (enough funds at the source, room at the destination) before moving anything.
- **Concurrency.** Each account is guarded by its own lock (`synchronized`). A transfer holds both accounts' locks, always taken in the same order (lower account id first), so concurrent transfers in opposite directions cannot deadlock.
- **`AccountRepository`** stores accounts in a `ConcurrentHashMap` keyed by `UUID`.
- **`AccountController`** exposes the REST endpoints; **`ApiExceptionHandler`** turns failures into HTTP errors.

## Running

Requires Java 21 and Maven.

```bash
# if your default JDK is not 21:
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS

mvn test               # run the test suite
mvn spring-boot:run    # start the API on http://localhost:8080
```

## Web interface

The responsive React + TypeScript application lives in `frontend/`. It calls the local Spring API through Vite's development proxy; it does not implement real authentication or store real money.

Requirements: Node.js 24 LTS (or a compatible recent Node release), npm, Java 21 and Maven.

Start the API in one terminal:

```bash
mvn spring-boot:run -Dspring-boot.run.arguments=--server.address=127.0.0.1
```

In another terminal:

```bash
cd frontend
npm ci
npm run dev
```

Open http://127.0.0.1:5173 and choose **Usar conta de teste**. Create a recipient account in the transfer flow to try transfers. All balances and transaction histories are maintained by the backend and reset on restart.

```bash
npm test                 # frontend unit and component tests (the 6 integration tests are skipped here)
npm run build            # TypeScript check and production build
npm run test:integration # 6 real API tests; start both local servers first
```

### Screens

The layout is mobile-first and checked at 320 px and 430–440 px wide (large phones such as the iPhone 16 Pro Max); on a desktop it is shown as a centred column. The visual identity is Nimbo's own: mist white, night-blue text, soft fog blue, green only for success.

- **Home.** A top bar with the Nimbo logo and profile avatar that stays pinned while scrolling (opaque, below the notch safe area). Greeting with the fictitious holder name, a light balance card with a show/hide toggle (remembered in this browser), the account id as a secondary copy button and a refresh button. A fixed bottom navigation links Home, Pix, Statement and Menu, and is hidden during transfers and other focused flows. The hidden balance uses the closed-eye Nimbo cloud mark. Main actions: **Pix** (opens the Pix area), **Transferir** (goes straight to the transfer by key), **Crédito de teste** and **Extrato**. Then the latest entries and a short list of **upcoming features** (credit card, Nimbo Reserva, loan) marked *Em breve*. They are not implemented: nothing can be contracted and no credit balance is shown. *Meu perfil* stores an optional photo and display nickname only in this browser, per test account. The nickname is not the account holder name. Switch account returns to the entry screen; sign out clears the remembered account ID. Account closure is marked as upcoming.
- **Pix area.** Four shortcuts (*Ler QR Code*, *Pix Copia e Cola*, *Minhas chaves*, *Gerar QR Code*), suggestions taken from the fictitious example recipients already saved in this browser, and **Nova transferência**, which opens the usual lookup → amount → review → confirm flow. Back always returns to the screen you came from.

### Simulated QR Code and Copia e Cola

This is **not** the Central Bank's Pix QR Code (EMV/BR Code). Nimbo uses its own text format, readable only by Nimbo:

```
NIMBO-PIX|1|<key type>|<canonical key>|<keyId>|<amount in cents, or empty>
NIMBO-PIX|1|EMAIL|lia.cirro.1234@nimbo.test|6f1c…|1250
```

- **Generate.** *Gerar QR Code* always receives into the session's own test account, so there is no key or holder to choose. The screen asks only for the amount (required and positive by default) or, with **Quem paga escolhe o valor** ticked, no amount at all. On tapping *Gerar QR Code* the app lists the account's keys and uses the random key if there is one, otherwise the first registered key. If there are none, it asks the backend for a fictitious random key, only at that moment. The list is read again on every generation, so a key created once is reused instead of duplicated. Repeated taps are ignored while a generation is running, and a result requested before the user edited the form is discarded. The key appears only after the code is generated. The code is drawn locally with the [`qrcode`](https://www.npmjs.com/package/qrcode) package, with a 4-module quiet zone. The text can be copied and the PNG downloaded. The holder name is not in the code; the payer sees the name returned by the API lookup.
- **Read.** *Ler QR Code* reads a PNG/JPG chosen by the user, or the camera, which turns on only after a tap on *Usar câmera* (`getUserMedia`, rear camera preferred). The stream stops when a code is recognised, when the user stops it, when the tab is hidden and when the screen closes. A refused permission or a missing camera shows a message, and the file option is always available. Decoding uses [`jsQR`](https://www.npmjs.com/package/jsqr) in the browser; images and codes are never sent to external services.
- **Validation.** *Pix Copia e Cola* accepts the same text. Real Pix codes (`000201…`, `br.gov.bcb.pix`), links and any other content are refused, and links in a QR Code are never opened. Every field is checked: prefix, version, key type, canonical key, lowercase UUID `keyId`, and an optional positive whole number of cents up to the balance limit.
- **Payment.** A valid code does not send anything by itself. The app looks the key up again in the API and requires the current `keyId` to match the one in the code. If the key was removed or registered again, the code is refused, so an old QR Code never redirects money to a new holder. Then it goes through the existing amount (locked when the code has one), review and confirmation steps. The transfer still sends the `keyId`, so the backend repeats the check.

No backend change was needed for this.

The app is intended for local demonstrations only. Do not expose the simulator publicly because accounts are not authenticated.

Outputs show a short processing animation while the request is pending; a blue wave and a smiling cloud appear only after a successful API response, and a red wave with the sad cloud appears for failure or uncertainty. Reduced-motion preferences are respected.

## API

All amounts are integer cents in JSON numbers (`"amountCents": 1050` means R$ 10,50).

| Method | Path | Body | Success |
|---|---|---|---|
| `POST` | `/accounts` | – | `200`, the new account id as a JSON string |
| `GET` | `/accounts/{id}` | – | `200`, the balance in cents as a bare number (`404`, empty body, if unknown) |
| `POST` | `/accounts/{id}/deposits` | `{"amountCents": 10000}` | `200`, the statement entry |
| `POST` | `/accounts/{id}/withdrawals` | `{"amountCents": 2500}` | `200`, the statement entry |
| `POST` | `/transfers` | `{"fromAccountId": "…", "toAccountId": "…", "amountCents": 3000}` | `200`, the debit entry on the source account |
| `GET` | `/accounts/{id}/statement` | – | `200`, balance plus every entry, oldest first |

### Example session

```bash
ALICE=$(curl -s -X POST localhost:8080/accounts | tr -d '"')
BOB=$(curl -s -X POST localhost:8080/accounts | tr -d '"')

curl -s -X POST localhost:8080/accounts/$ALICE/deposits \
     -H 'Content-Type: application/json' -d '{"amountCents": 10000}'
# {"transactionId":"…","type":"DEPOSIT","amountCents":10000,"balanceAfterCents":10000,
#  "counterpartyAccountId":null,"timestamp":"2026-12-22T12:00:00.123Z"}

curl -s -X POST localhost:8080/accounts/$ALICE/withdrawals \
     -H 'Content-Type: application/json' -d '{"amountCents": 2500}'

curl -s -X POST localhost:8080/transfers -H 'Content-Type: application/json' \
     -d "{\"fromAccountId\":\"$ALICE\",\"toAccountId\":\"$BOB\",\"amountCents\":3000}"
# {"transactionId":"…","type":"TRANSFER_OUT","amountCents":3000,"balanceAfterCents":4500,
#  "counterpartyAccountId":"<BOB>","timestamp":"…"}

curl -s localhost:8080/accounts/$BOB          # 3000

curl -s localhost:8080/accounts/$ALICE/statement
# {"accountId":"<ALICE>","balanceCents":4500,"transactions":[
#   {"type":"DEPOSIT","amountCents":10000,"balanceAfterCents":10000,…},
#   {"type":"WITHDRAWAL","amountCents":2500,"balanceAfterCents":7500,…},
#   {"type":"TRANSFER_OUT","amountCents":3000,"balanceAfterCents":4500,"counterpartyAccountId":"<BOB>",…}]}
```

Both sides of a transfer share the same `transactionId`, so the `TRANSFER_OUT` on one statement can be matched with the `TRANSFER_IN` on the other.

### Simulated Pix

Pix here is a local simulation: no Central Bank, no real banks, fictitious names and test-only e-mail domains (`@nimbo.test`, `example.com`, …). Account ids never leave the server in Pix responses.

| Method | Path | Body | Success |
|---|---|---|---|
| `GET` | `/accounts/{id}/pix-keys` | – | `200`, the account's keys |
| `POST` | `/accounts/{id}/pix-keys` | `{"key": "ana@nimbo.test"}` (`"type"` only for ambiguous 11 digits) | `201`, the new key with its `keyId` |
| `POST` | `/accounts/{id}/pix-keys/random` | – | `201`, a server-generated random key |
| `DELETE` | `/accounts/{id}/pix-keys/{keyId}` | – | `204` |
| `GET` | `/accounts/{id}/pix/recipient?key=…[&type=…]` | – | `200`, `{"keyId", "holderName", "keyType", "key"}` |
| `POST` | `/accounts/{id}/pix/transfers` | `{"key": "…", "keyId": "…", "amountCents": 1250, "description": "…"}` | `200`, the debit entry |
| `POST` | `/pix/demo-recipients` | – | `201`, a fictitious recipient with an e-mail and a random key |

**Lookup, then confirm.** The lookup returns the `keyId` of the key record it found. It identifies that registration, not the account, and a new one is generated every time a key is registered, even when the same account registers the same value again. The transfer must send that `keyId` back. If the key was removed or registered again between the lookup and the confirmation, the current record has a different `keyId` (or none) and the transfer is refused with `409 PIX_KEY_CHANGED`. No balance or statement changes. The destination account comes from the immutable record that was checked, so a removal that happens at the same moment can never send the money to a new holder of the key. The web app reacts by returning to the recipient search, with the key, amount and description still filled in, so the user sees the current holder before confirming again.

### Errors

Errors (except the legacy `404` of `GET /accounts/{id}`) are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem documents with a stable `code`:

```bash
curl -s -X POST localhost:8080/accounts/$BOB/withdrawals \
     -H 'Content-Type: application/json' -d '{"amountCents": 999999}'
# {"type":"about:blank","title":"Unprocessable Entity","status":422,
#  "detail":"Insufficient funds: balance is 3000 cents, requested 999999.",
#  "code":"INSUFFICIENT_FUNDS", …}
```

| Status | `code` | When |
|---|---|---|
| 400 | `INVALID_AMOUNT` | `amountCents` missing, `null`, zero or negative |
| 400 | `MALFORMED_REQUEST` | invalid JSON, fractional or string amount (`10.5`, `"100"`), amount above `2147483647`, invalid UUID in the body (including `keyId`), unknown Pix key type |
| 400 | – | `fromAccountId`/`toAccountId` missing, or invalid UUID in the path |
| 400 | `INVALID_PIX_KEY` / `AMBIGUOUS_PIX_KEY` | Pix key in a wrong format, or 11 digits that need `type` (CPF or phone) |
| 400 | `INVALID_DESCRIPTION` | Pix description over 140 characters or with control characters |
| 400 | `PIX_KEY_ID_REQUIRED` | Pix transfer without the `keyId` from the lookup |
| 404 | `ACCOUNT_NOT_FOUND` | an account in the path or the transfer body does not exist |
| 404 | `PIX_KEY_NOT_FOUND` | no account uses the Pix key (lookup, removal) |
| 409 | `PIX_KEY_ALREADY_REGISTERED` | the Pix key is already registered |
| 409 | `PIX_KEY_CHANGED` | the Pix key was removed or registered again after the lookup |
| 422 | `PIX_KEY_LIMIT_REACHED` | the account already has 5 Pix keys |
| 415 | – | body not sent as `application/json` |
| 422 | `INSUFFICIENT_FUNDS` | withdrawal/transfer larger than the balance |
| 422 | `SELF_TRANSFER` | `fromAccountId` equals `toAccountId`, or the Pix key belongs to the payer |
| 422 | `BALANCE_LIMIT_EXCEEDED` | the credited balance would exceed `2147483647` cents |

A refused request never changes any balance or statement.

## Tests

`mvn test` runs 155 tests:

- `AccountTest`: business rules of the domain class (successful operations, invalid amounts, insufficient funds, self-transfer, overflow, no partial effects, statement order).
- `AccountConcurrencyTest`: thousands of operations from 32 threads at once: opposite-direction transfers (deadlock detection by timeout), racing withdrawals that must never overdraw, lost-update checks for deposits, and random transfers across six accounts with money-conservation and history-replay invariants.
- `AccountApiTest`: the HTTP API through Spring MVC, including the compatibility of `POST /accounts` and `GET /accounts/{id}`, every error status above, and statements.
- `ConcurrentHttpTransfersTest`: concurrent transfers against a real embedded Tomcat on a random port.
- `PixKeysTest`, `PixKeyRegistryTest`, `PixApiTest`: Pix key formats, the key registry, lookup and transfer by key, including a missing `keyId` and keys removed and registered again by another account or by the same one.
- `PixKeyRaceTest`: a key keeps changing owner while 8 threads look it up and pay; every cent must reach the holder shown by its own lookup.

## Current limitations

- **In-memory persistence.** All accounts and statements live in the JVM heap and are lost on restart. Statements grow without bound and there is no pagination. A real version would use a database with transactions (for example `SELECT … FOR UPDATE` row locks or optimistic versioning) and would store the statement as an append-only ledger table. The locking here only works inside one JVM, so running two instances would break consistency.
- **No authentication or authorization.** Anyone who knows an account id can read its balance and statement, and can deposit, withdraw or transfer from it. Account ids are random UUIDs, but they are not credentials. Login, token-based auth (for example Spring Security with JWT/OAuth2) and ownership checks are still to do.
- **No idempotency.** A retried `POST` (for example after a network timeout) executes again. Production APIs accept an `Idempotency-Key` header.
- **Single currency, `int` cents.** The maximum balance is 2,147,483,647 cents (about R$ 21 million). Moving to `long` would raise the limit without changing the design.
- No account closing, holder data, limits, fees or audit logging.

## Tech stack

Java 21, Spring Boot 3.5 (Spring Web), Maven, JUnit 5 + AssertJ + Spring MockMvc. React, TypeScript, Vite and Vitest power the local web interface, with Lucide icons, `qrcode` for generating and `jsqr` for reading the simulated QR Codes.
