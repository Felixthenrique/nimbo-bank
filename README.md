# Nimbo

Nimbo is a digital banking simulator built with Java 21 and Spring Boot. It reproduces the core of a bank account: opening accounts, depositing, withdrawing and transferring money between accounts, and showing a statement. Every operation is checked by the backend before any balance changes.

The backend MVP is runnable: the REST API below is implemented and covered by tests. A local web interface in React and TypeScript ([`frontend/`](#web-interface)) consumes this API. It is a simulator: no real money and no real credentials are involved.

For a guided tour of the code (design decisions, concurrency, likely interview questions), see [`docs/WALKTHROUGH.md`](docs/WALKTHROUGH.md).

## How it works

Each account receives a unique `UUID` when it is created and keeps its balance in integer cents (`10_000` = R$ 100,00). Using whole numbers instead of `double` avoids the rounding errors that floating point causes with money.

- **`Account`** owns the business rules. Deposits, withdrawals and transfers reject zero or negative amounts, a withdrawal or transfer larger than the balance is refused, a transfer to the same account is refused, and no balance may go above `Integer.MAX_VALUE` cents (overflow protection). It is a plain domain class (unit-tested without Spring) that is also mapped as the `accounts` row.
- **Persistence.** Everything lives in **PostgreSQL 16** through Spring Data JPA: accounts, the append-only statement (`ledger_entries`), Pix keys, PIN hashes with their failure counter and lock, and registered WebAuthn devices. Data survives restarts. The schema is owned by **Flyway** migrations; Hibernate only validates it (`ddl-auto=validate`).
- **Atomicity.** **`AccountService`** runs each movement in one database transaction: the new balance(s) and the ledger entries (both sides of a transfer, sharing one `transactionId`) are committed together or not at all. A refused operation leaves balances and history untouched.
- **Concurrency.** Before applying the rules, the service locks the involved account rows with `SELECT … FOR UPDATE`, always in the same order (lower account id first), so opposite transfers cannot deadlock and no update is lost, even across several app instances. The statement is ordered by an identity column written while the row lock is held, so it is always in balance order.
- **`AccountController`** validates input, checks the accounts exist and spends the confirmation token; **`ApiExceptionHandler`** turns failures into HTTP errors.

## Running

Requires Java 21, Maven and a local PostgreSQL 16.

The connection comes **only** from three environment variables. There is deliberately no default URL, so the app never falls back to some other database on the machine. Never commit the password.

| Variable | Example |
|---|---|
| `NIMBO_DB_URL` | `jdbc:postgresql://127.0.0.1:55432/nimbo_demo` |
| `NIMBO_DB_USER` | `nimbo` |
| `NIMBO_DB_PASSWORD` | *(local secret, never committed)* |

The easiest way to get a database is the included [`compose.yaml`](compose.yaml): PostgreSQL 16 bound to **127.0.0.1:55432 only** (not exposed on the network), with a `nimbo_demo` database for the app and a `nimbo_test` database for the tests.

```bash
cp .env.example .env        # then change NIMBO_DB_PASSWORD; .env is git-ignored
docker compose --env-file .env up -d
set -a; source .env; set +a # export the three variables in this shell

# if your default JDK is not 21:
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS

mvn spring-boot:run    # migrates nimbo_demo and starts the loopback-only API on http://localhost:8080
```

### Database schema and migrations

Migrations live in [`src/main/resources/db/migration`](src/main/resources/db/migration) and run automatically at startup (Flyway, `V<n>__description.sql`). Hibernate never creates or alters tables (`ddl-auto=validate`), and Flyway `clean` is disabled. To change the schema, add a new `V2__….sql` file; never edit an applied migration.

`V1__create_core_schema.sql` creates:

- **`accounts`**: id, fictitious holder name, `balance_cents integer` with `CHECK (balance_cents >= 0)`. `integer` is exactly the Java `int` limit, so the database also refuses overflow.
- **`ledger_entries`**: one immutable row per affected account (two per transfer). `entry_id` (identity) gives the order; `(account_id, transaction_id)` is unique; amounts must be positive and `balance_after_cents` non-negative. Counterparty name, Pix key and description are **snapshots** taken at the time of the operation, so removing a key later never changes the statement. The counterparty account id is always stored for transfers, but the API still hides it for Pix transfers, as before.
- **`pix_keys`**: `key_value` is `UNIQUE` across the whole database. A new `key_id` is generated on every registration. Registration uses `INSERT … ON CONFLICT DO NOTHING`, so a taken value is reported as `409` without a SQL error that would poison the transaction. The five-keys-per-account limit is checked with the account row locked.
- **`pin_credentials`**: 16-byte salt, iteration count, 32-byte PBKDF2 hash, `failed_attempts`, `locked_until`. No plaintext PIN.
- **`webauthn_user_handles`** and **`webauthn_credentials`**: random 32-byte user handle per account, credential id, COSE public key and signature counter. None of these are secrets; the private key never leaves the device.

**Not persisted on purpose:** movement authorization tokens and pending WebAuthn challenges stay in memory with their short expiry. A restart invalidates them, and the client simply confirms again.

## Web interface

The responsive React + TypeScript application lives in `frontend/`. It calls the local Spring API through Vite's development proxy; it does not implement real authentication or store real money.

Requirements: Node.js 24 LTS (or a compatible recent Node release), npm, Java 21 and Maven.

Start the API in one terminal (with the database variables above exported):

```bash
mvn spring-boot:run -Dspring-boot.run.arguments=--server.address=127.0.0.1
```

In another terminal:

```bash
cd frontend
npm ci
npm run dev
```

Open http://127.0.0.1:5173 and choose **Usar conta de teste**. Create a recipient account in the transfer flow to try transfers. All balances and transaction histories are kept by the backend in PostgreSQL and survive restarts.

```bash
npm test                 # frontend unit and component tests (the 7 integration tests are skipped here)
npm run build            # TypeScript check and production build
npm run test:integration # 7 real API tests (incl. PIN/token); start both local servers first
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

### Movement confirmation (test PIN and device biometrics)

> **Demo only.** There is still **no login**: anyone who knows an account id can read it. The movement PIN is a *fictitious 6-digit test PIN* for this simulator, never a real bank or phone password. PIN hashes, failure counters, locks and registered device public keys are stored in PostgreSQL, so a restart neither lets someone create a new PIN nor clears a lock. Tokens and pending device challenges are short-lived and in memory only, so a restart invalidates them on purpose. Nothing here is a production guarantee.

- **Pix flow.** Key → amount → review → **Continuar** → *Confirme o Pix*: the masked 6-digit PIN field and **Confirmar Pix**. If the account has no PIN yet, the screen explains it and lets the user create and repeat a fictitious PIN; afterwards the user still types the PIN and taps **Confirmar Pix** — nothing is sent automatically. A wrong PIN stays on the screen (field cleared, attempts left). Only after the server issues the authorization does the existing `ProcessingScreen` run, and the blue/red result still comes from the API response.
- **Profile → Segurança** creates the PIN, changes it (current PIN required; there is no reset, since there is no login to prove ownership) and manages the device.
- **"Usar biometria do aparelho"** appears only when `PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()` is true, the page is a secure context and its host equals the configured RP ID, and a device was registered in *Segurança* (with an explicit tap and the current PIN; no passkey is ever created automatically). The OS may ask for Face ID, a fingerprint or the device's own PIN/password. Cancel or failure returns to the PIN and never resends the Pix. Browsers without support keep using the PIN.

**Backend enforcement.** `POST /accounts/{id}/pix/transfers`, the legacy `POST /transfers` and `POST /accounts/{id}/withdrawals` all require the `X-Nimbo-Authorization` header. The token is random (32 bytes, `SecureRandom`), single use, valid for 2 minutes and bound to the full operation: source account, type (`PIX`/`TRANSFER`/`WITHDRAWAL`), recipient (`toAccountId`, or Pix key type + canonical key + `keyId`), integer amount and normalized description. It is consumed atomically (compare-and-set) before the balance is touched; a missing, unknown, expired, reused or mismatched token is refused with no balance or statement change, and a mismatched token is burned. Malformed requests (invalid amount, missing `keyId`, unknown account) are refused before the token is spent. Deposits, `GET /accounts/{id}`, statements and Pix key management stay open. The `Account` domain class itself has no PIN logic; the controllers enforce it.

**PIN storage.** PBKDF2-HMAC-SHA256, 600 000 iterations (OWASP 2023), 16-byte random salt per PIN, constant-time comparison (`MessageDigest.isEqual`); iterations are stored with each hash. Only the hash is kept. The PIN travels only in JSON bodies (as `char[]`, wiped after use), never in URLs, responses, logs or `localStorage`. Weak new PINs (identical digits, straight sequences, repeated two- or three-digit blocks and three pairs, such as `111111`, `123456`, `654321`, `121212`, `123123`, `112233`) are refused at registration and change. 5 wrong PINs per account lock confirmation for 5 minutes (`429`, `Retry-After`). Concurrent wrong attempts are counted one by one with the PIN row locked (`SELECT … FOR UPDATE`). A wrong attempt is committed before the error is returned, so the counter and the lock are durable.

**WebAuthn.** Verified on the server with Yubico's official [`webauthn-server-core` 2.10.1](https://developers.yubico.com/java-webauthn-server/JavaDoc/webauthn-server-core/2.10.1/): exact RP ID and origins from properties, `userVerification: required`, platform authenticator requested, challenge single use with 2-minute expiry, signature, owner account and signature counter checked. The counter is read and updated in one transaction with the account's user-handle row locked, and registered devices survive restarts. A successful assertion only yields a movement token for the operation stored with the challenge; the client never sends a "verified" flag, and no biometric data reaches the server. Attestation is not requested (`none`); trust comes from the PIN checked at registration.

```properties
nimbo.security.webauthn.rp-id=localhost
nimbo.security.webauthn.origins=http://localhost:5173   # exact origin, port included
```

- Open the app at **http://localhost:5173** for biometrics (localhost over HTTP is a secure context). From **http://127.0.0.1** the browser refuses the `localhost` RP ID, so only the PIN is offered.
- On a **real phone** this needs the app served over trusted HTTPS on a real domain, with `rp-id`/`origins` set to it — a future deployment, not part of this demo. Do not expose the simulator on the network.
- **Not verified with physical biometrics.** Server verification is tested with a software authenticator that signs real P-256 assertions (`WebAuthnApiTest`); the browser side is tested with mocks. A separate headless Chromium QA run also registered a virtual platform authenticator and confirmed a simulated Pix through the live Vite proxy, verifying the payer balance. No real credential or physical biometric was used.

| Method | Path | Body | Success |
|---|---|---|---|
| `GET` | `/accounts/{id}/security` | – | `200`, `pinConfigured`, `pinLocked`, `retryAfterSeconds`, `remainingAttempts`, `device{enabled, rpId, credentials}` |
| `POST` | `/accounts/{id}/security/pin` | `{"pin","pinConfirmation"}` | `201` (once per account) |
| `PUT` | `/accounts/{id}/security/pin` | `{"currentPin","newPin","newPinConfirmation"}` | `200` |
| `POST` | `/accounts/{id}/security/pin/verification` | `{"pin"}` | `204` |
| `POST` | `/accounts/{id}/security/authorizations` | `{"pin","operation":{…}}` | `201`, `{"token","expiresAt","method":"PIN"}` |
| `POST` | `/accounts/{id}/security/webauthn/registration-options` | `{"pin"}` | `200`, `{requestId, publicKey}` |
| `POST` | `/accounts/{id}/security/webauthn/registrations` | `{"requestId","credential"}` | `201` |
| `POST` | `/accounts/{id}/security/webauthn/authentication-options` | `{"operation":{…}}` | `200`, `{requestId, publicKey}` |
| `POST` | `/accounts/{id}/security/webauthn/authorizations` | `{"requestId","credential"}` | `201`, `{"token","expiresAt","method":"WEBAUTHN"}` |
| `POST` | `/accounts/{id}/security/webauthn/credentials/removal` | `{"credentialId","pin"}` | `204` |

`operation` is `{"type":"PIX","key","keyType","keyId","amountCents","description"}`, `{"type":"TRANSFER","toAccountId","amountCents"}` or `{"type":"WITHDRAWAL","amountCents"}`.

```bash
curl -s -X POST localhost:8080/accounts/$ALICE/security/pin -H 'Content-Type: application/json' \
     -d '{"pin":"246810","pinConfirmation":"246810"}'
TOKEN=$(curl -s -X POST localhost:8080/accounts/$ALICE/security/authorizations -H 'Content-Type: application/json' \
     -d '{"pin":"246810","operation":{"type":"WITHDRAWAL","amountCents":2500}}' | sed 's/.*"token":"\([^"]*\)".*/\1/')
curl -s -X POST localhost:8080/accounts/$ALICE/withdrawals -H 'Content-Type: application/json' \
     -H "X-Nimbo-Authorization: $TOKEN" -d '{"amountCents": 2500}'
```

Pix shows a neutral animated cloud for at least three seconds and until the API responds. Test credit stays on the review screen while the request is pending, with no artificial delay. A blue wave and a smiling cloud appear only after a successful API response, and a red wave with the sad cloud appears for failure or uncertainty. Reduced-motion preferences are respected.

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

# Saídas exigem um token de confirmação (ver "Movement confirmation" acima).
curl -s -X POST localhost:8080/accounts/$ALICE/withdrawals -H "X-Nimbo-Authorization: $TOKEN" \
     -H 'Content-Type: application/json' -d '{"amountCents": 2500}'

curl -s -X POST localhost:8080/transfers -H "X-Nimbo-Authorization: $TOKEN2" -H 'Content-Type: application/json' \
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
| 401 | `AUTHORIZATION_REQUIRED` | withdrawal, transfer or Pix without `X-Nimbo-Authorization` |
| 403 | `AUTHORIZATION_INVALID` / `_EXPIRED` / `_ALREADY_USED` / `_MISMATCH` | unknown, expired, reused token, or token issued for another operation |
| 400 | `INVALID_PIN_FORMAT` / `WEAK_PIN` / `PIN_CONFIRMATION_MISMATCH` / `INVALID_OPERATION` | PIN not 6 digits, trivial PIN, confirmation differs, operation incomplete |
| 403 | `PIN_INCORRECT` | wrong PIN; `remainingAttempts` in the body |
| 409 | `PIN_NOT_CONFIGURED` / `PIN_ALREADY_CONFIGURED` | no PIN yet / PIN can only be created once |
| 429 | `PIN_LOCKED` | too many wrong PINs; `retryAfterSeconds` and `Retry-After` |
| 403 | `WEBAUTHN_FAILED` / `WEBAUTHN_CHALLENGE_INVALID` | device response not verified / challenge unknown, expired or used |
| 409 | `WEBAUTHN_NOT_REGISTERED` / `WEBAUTHN_DISABLED` | no device registered / feature off |

A refused request never changes any balance or statement.

## Tests

`mvn test` runs 237 tests against a **real PostgreSQL test database**, with no mocks and no in-memory substitute. Point the same three variables at a database whose name ends in `_test`:

```bash
export NIMBO_DB_URL=jdbc:postgresql://127.0.0.1:55432/nimbo_test
export NIMBO_DB_USER=nimbo
export NIMBO_DB_PASSWORD=...   # your local secret
mvn clean test
```

`TestDatabaseGuard` (test classpath only) aborts the run before any connection unless the URL is `127.0.0.1`/`localhost` and the database name ends in `_test`, so Flyway and the tests never touch `nimbo_demo` or another PostgreSQL. The tests never drop, truncate or delete data. Each test creates fresh accounts and random synthetic Pix values, so runs can be repeated on the same database.

Withdrawal, transfer and Pix fixtures go through the real confirmation (`TestAuth` registers the test PIN and requests a token per operation); only the deliberate "no authorization" cases skip it. Tests use 1 000 PBKDF2 iterations (`src/test/resources/config/application.properties`) for speed; same algorithm and code path.

- `SecurityApiTest`: PIN create-once, format/weak/confirmation errors, change with current PIN, 5 failures → lock and unlock (controlled clock), lock per account, missing/invalid/expired/reused/tampered tokens (amount, destination, type, account, Pix `keyId` and description), refused operations leave balance and statement intact, PIN and token absent from responses and logs.
- `WebAuthnApiTest`: a software P-256 authenticator registers and signs through the API; success authorizes only the operation in the challenge; wrong origin/port/scheme, wrong RP ID, missing UV, other key, other challenge, reused or expired challenge, non-increasing counter, another account's device and a bare `{"verified": true}` are all refused.
- `PinAndTokenUnitTest`: salt/hash properties, stored iterations, weak-PIN rules, token randomness, expiry, single use and a 16-thread race per token.
- `ConcurrentHttpTransfersTest` also sends the same token from 32 parallel requests (exactly one succeeds) and 40 parallel wrong PINs (exactly 4 `PIN_INCORRECT`, then `PIN_LOCKED`).
- `PinPersistenceTest`: the `pin_credentials` row holds only salt (16 B), iterations and hash (32 B), with no trace of the PIN; the same PIN gets different salts and hashes; wrong attempts and the lock are committed even though the request fails; a PIN change replaces salt and hash; concurrent first registrations have exactly one winner.
- `RestartPersistenceTest`: starts the full application three times on random ports against the same test database and drives it over HTTP. It checks that statements (byte-identical JSON: `transactionId`s, timestamps, Pix snapshots), balances, Pix keys with the same `keyId`, the PIN, the failure counter, the lock and the WebAuthn device with its signature counter all survive restarts. A second PIN cannot be created after a restart. An old token and an old pending challenge are refused after restart, and a replayed device counter is refused.
- `PersistentLedgerTest`: service-level tests over real connections. Opposite transfers neither deadlock nor lose updates; racing withdrawals never overdraw; 1 000 concurrent deposits are all counted; random transfers keep every statement replayable, conserve money and always produce exactly two matching sides. A failure after a transfer and a database error in the middle of one leave no partial write. Direct SQL that breaks the rules (negative balance, overflow, zero amount, transfer without counterparty) is refused by the schema. Removing the `FOR UPDATE` lock makes these tests fail, which was checked.
- `TestDatabaseGuardTest`: which database URLs the test guard accepts.

- `AccountTest`: business rules of the domain class, without Spring or a database (successful operations, invalid amounts, insufficient funds, self-transfer, overflow, no partial effects, statement order).
- `AccountConcurrencyTest`: thousands of operations from 32 threads at once: opposite-direction transfers (deadlock detection by timeout), racing withdrawals that must never overdraw, lost-update checks for deposits, and random transfers across six accounts with money-conservation and history-replay invariants.
- `AccountApiTest`: the HTTP API through Spring MVC, including the compatibility of `POST /accounts` and `GET /accounts/{id}`, every error status above, and statements.
- `ConcurrentHttpTransfersTest`: concurrent transfers against a real embedded Tomcat on a random port.
- `PixKeysTest`, `PixKeyRegistryTest`, `PixApiTest`: Pix key formats, the key registry, lookup and transfer by key, including a missing `keyId` and keys removed and registered again by another account or by the same one (new `keyId` each time). The registry tests run on PostgreSQL: concurrent registration of one value has one winner, 80 parallel registrations never exceed five keys, the `UNIQUE` constraint refuses a direct duplicate `INSERT`, and a taken value inside a transaction does not force a rollback.
- `PixKeyRaceTest`: a key keeps changing owner while 8 threads look it up and pay; every cent must reach the holder shown by its own lookup.

## Current limitations

- **Statements are not paginated** and grow without bound. Pix key lookups are not locked against a concurrent removal; as before, a confirmed Pix still pays the holder shown by the lookup (`keyId`).
- **Tokens and challenges are per instance.** They live in one JVM's memory. Balances and PIN locks are consistent across several instances (database locks), but a token issued by one instance is not valid on another.
- **Local database only.** The compose file binds PostgreSQL to `127.0.0.1`; there is no TLS, backup or role separation (the app user owns the schema and runs migrations).
- **No login.** Anyone who knows an account id can read its balance and statement and deposit into it. Money only leaves an account with a confirmation token (test PIN or registered device), but that is a per-operation check, not account authentication: no sessions, CSRF protection, rate limiting by IP or audit trail. Account ids are random UUIDs, but they are not credentials. Login, token-based auth (for example Spring Security with JWT/OAuth2) and ownership checks are still to do.
- **No idempotency.** A retried `POST` (for example after a network timeout) executes again. Production APIs accept an `Idempotency-Key` header.
- **Single currency, `int` cents.** The maximum balance is 2,147,483,647 cents (about R$ 21 million). Moving to `long` would raise the limit without changing the design.
- No account closing, holder data, limits, fees or audit logging.

## Tech stack

Java 21, Spring Boot 3.5 (Spring Web, Spring Data JPA/Hibernate), PostgreSQL 16, Flyway, Maven, JUnit 5 + AssertJ + Spring MockMvc. React, TypeScript, Vite and Vitest power the local web interface, with Lucide icons, `qrcode` for generating and `jsqr` for reading the simulated QR Codes.
