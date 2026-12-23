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
npm test                 # 75 frontend tests
npm run build            # TypeScript check and production build
npm run test:integration # 2 real API tests; start both local servers first
```

The app is intended for local demonstrations only. Do not expose the simulator publicly because accounts are not authenticated.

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
| 400 | `MALFORMED_REQUEST` | invalid JSON, fractional or string amount (`10.5`, `"100"`), amount above `2147483647`, invalid UUID in the body |
| 400 | – | `fromAccountId`/`toAccountId` missing, or invalid UUID in the path |
| 404 | `ACCOUNT_NOT_FOUND` | an account in the path or the transfer body does not exist |
| 415 | – | body not sent as `application/json` |
| 422 | `INSUFFICIENT_FUNDS` | withdrawal/transfer larger than the balance |
| 422 | `SELF_TRANSFER` | `fromAccountId` equals `toAccountId` |
| 422 | `BALANCE_LIMIT_EXCEEDED` | the credited balance would exceed `2147483647` cents |

A refused request never changes any balance or statement.

## Tests

`mvn test` runs 62 tests:

- `AccountTest`: business rules of the domain class (successful operations, invalid amounts, insufficient funds, self-transfer, overflow, no partial effects, statement order).
- `AccountConcurrencyTest`: thousands of operations from 32 threads at once: opposite-direction transfers (deadlock detection by timeout), racing withdrawals that must never overdraw, lost-update checks for deposits, and random transfers across six accounts with money-conservation and history-replay invariants.
- `AccountApiTest`: the HTTP API through Spring MVC, including the compatibility of `POST /accounts` and `GET /accounts/{id}`, every error status above, and statements.
- `ConcurrentHttpTransfersTest`: concurrent transfers against a real embedded Tomcat on a random port.

## Current limitations

- **In-memory persistence.** All accounts and statements live in the JVM heap and are lost on restart. Statements grow without bound and there is no pagination. A real version would use a database with transactions (for example `SELECT … FOR UPDATE` row locks or optimistic versioning) and would store the statement as an append-only ledger table. The locking here only works inside one JVM, so running two instances would break consistency.
- **No authentication or authorization.** Anyone who knows an account id can read its balance and statement, and can deposit, withdraw or transfer from it. Account ids are random UUIDs, but they are not credentials. Login, token-based auth (for example Spring Security with JWT/OAuth2) and ownership checks are still to do.
- **No idempotency.** A retried `POST` (for example after a network timeout) executes again. Production APIs accept an `Idempotency-Key` header.
- **Single currency, `int` cents.** The maximum balance is 2,147,483,647 cents (about R$ 21 million). Moving to `long` would raise the limit without changing the design.
- No account closing, holder data, limits, fees or audit logging.

## Tech stack

Java 21, Spring Boot 3.5 (Spring Web), Maven, JUnit 5 + AssertJ + Spring MockMvc. React, TypeScript, Vite and Vitest power the local web interface.
