# Nimbo: Technical reference

[Back to project overview](../README.md) · [Backend walkthrough](WALKTHROUGH.md)

Detailed developer documentation for the educational simulator.

- [Architecture](#how-it-works)
- [Running locally](#running)
- [Database schema and migrations](#database-schema-and-migrations)
- [Login and authorization](#login-session-and-authorization)
- [Web interface](#web-interface)
- [API reference](#api)
- [Tests](#tests)

## How it works

Each account receives a unique `UUID` when it is created and keeps its balance in integer cents (`10_000` = R$ 100,00). Using whole numbers instead of `double` avoids the rounding errors that floating point causes with money.

- **`Account`** owns the business rules. Deposits, withdrawals and transfers reject zero or negative amounts, a withdrawal or transfer larger than the balance is refused, a transfer to the same account is refused, and no balance may go above `Integer.MAX_VALUE` cents (overflow protection). It is a plain domain class (unit-tested without Spring) that is also mapped as the `accounts` row.
- **Persistence.** Everything lives in **PostgreSQL 16** through Spring Data JPA: accounts, user login hashes, the append-only statement (`ledger_entries`), Pix keys, PIN hashes with their failure counter and lock, and registered WebAuthn devices. Data survives restarts. The schema is owned by **Flyway** migrations; Hibernate only validates it (`ddl-auto=validate`).
- **Atomicity.** **`AccountService`** runs each movement in one database transaction: the new balance(s) and the ledger entries (both sides of a transfer, sharing one `transactionId`) are committed together or not at all. A refused operation leaves balances and history untouched.
- **Idempotency.** Each movement requires a unique `Idempotency-Key` UUID scoped to the account. PostgreSQL serializes simultaneous retries, stores the original receipt atomically with the ledger entry, and rejects reused identifiers with different movement details. The same request returns the original receipt without moving the balance again, even after a server restart.
- **Concurrency.** Before applying the rules, the service locks the involved account rows with `SELECT … FOR UPDATE`, always in the same order (lower account id first), so opposite transfers cannot deadlock and no update is lost, even across several app instances. The statement is ordered by an identity column written while the row lock is held, so it is always in balance order.
- **`AccountController`** validates input, checks the accounts exist and spends the confirmation token; **`ApiExceptionHandler`** turns failures into HTTP errors.

### Backend module boundaries

Nimbo runs as one Spring Boot application with a shared PostgreSQL database. It is organized by business capability rather than independent deployments.

| Package | Responsibility |
| --- | --- |
| `account` | Account lifecycle, balance, ledger, transfers and idempotency |
| `pix` | Pix key registration, recipient lookup and payment flow |
| `auth` | Registration, sign-in, temporary access and session ownership |
| `security` | PIN, WebAuthn and movement authorization |
| `credit` | Simulated card, invoice, loan and score policies |
| `demo` | Public-demo quotas and temporary-account isolation |
| `web` | HTTP error translation shared by the modules |

Other modules use the operations exposed by `AccountService`. They do not access the internal JPA account entity or repository directly. Account creation returns an immutable `AccountReference` (ID and holder name); the opening balance policy stays inside the account module. Pix key changes take the existing account lock inside the caller's transaction, and Pix description normalization is shared by authorization and execution without calling an HTTP controller.

This keeps local database transactions and avoids introducing distributed communication for a simulator. Shared domain contracts and in-process service calls are intentional; the package boundaries are not separate deployments.

## Running

Requires Java 21, Maven and a local PostgreSQL 16.

The connection comes **only** from three environment variables. There is deliberately no default URL, so the app never falls back to some other database on the machine. Never commit the password.

| Variable | Example |
|---|---|
| `NIMBO_DB_URL` | `jdbc:postgresql://127.0.0.1:55432/nimbo_demo` |
| `NIMBO_DB_USER` | `nimbo` |
| `NIMBO_DB_PASSWORD` | *(local secret, never committed)* |

The easiest way to get a database is the included [`compose.yaml`](../compose.yaml): PostgreSQL 16 bound to **127.0.0.1:55432 only** (not exposed on the network), with a `nimbo_demo` database for the app and a `nimbo_test` database for the tests.

```bash
cp .env.example .env        # then change NIMBO_DB_PASSWORD; .env is git-ignored
docker compose --env-file .env up -d
set -a; source .env; set +a # export the three variables in this shell

# if your default JDK is not 21:
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # macOS

mvn spring-boot:run    # migrates nimbo_demo and starts the loopback-only API on http://localhost:8080
```

### Database schema and migrations

Migrations live in [`src/main/resources/db/migration`](../src/main/resources/db/migration) and run automatically at startup (Flyway, `V<n>__description.sql`). Hibernate never creates or alters tables (`ddl-auto=validate`), and Flyway `clean` is disabled. To change the schema, add a new versioned migration; never edit an applied migration.

`V1__create_core_schema.sql` creates:

- **`accounts`**: id, fictitious holder name, `balance_cents integer` with `CHECK (balance_cents >= 0)`. `integer` is exactly the Java `int` limit, so the database also refuses overflow.
- **`ledger_entries`**: one immutable row per affected account (two per transfer). `entry_id` (identity) gives the order; `(account_id, transaction_id)` is unique; amounts must be positive and `balance_after_cents` non-negative. Counterparty name, Pix key and description are **snapshots** taken at the time of the operation, so removing a key later never changes the statement. The counterparty account id is always stored for transfers, but the API still hides it for Pix transfers, as before.
- **`pix_keys`**: `key_value` is `UNIQUE` across the whole database. A new `key_id` is generated on every registration. Registration uses `INSERT … ON CONFLICT DO NOTHING`, so a taken value is reported as `409` without a SQL error that would poison the transaction. The five-keys-per-account limit is checked with the account row locked.
- **`pin_credentials`**: 16-byte salt, iteration count, 32-byte PBKDF2 hash, `failed_attempts`, `locked_until`. No plaintext PIN.
- **`webauthn_user_handles`** and **`webauthn_credentials`**: random 32-byte user handle per account, credential id, COSE public key and signature counter. None of these are secrets; the private key never leaves the device.

`V2__add_user_logins.sql` (additive; V1 is untouched) creates **`user_logins`**: `user_id`, a unique `account_id` (FK to `accounts`), a unique lowercase `email` that must end in `@nimbo.test`, and `password_hash` that must look like `{bcrypt}$2…`. `V3__allow_nimbo_internal_email.sql` additionally accepts internal `@nimbo.com` login addresses, retaining the original `@nimbo.test` addresses. These are local login identifiers, not real mailboxes. Accounts created before V2 keep their data but have no login row (see [Login, session and authorization](#login-session-and-authorization)).

`V4__movement_idempotency.sql` creates **`movement_idempotency`**, linking each account and request UUID to the committed ledger transaction and its original response.

`V5` establishes simulated opening balances. `V6` through `V9` add the credit engine, card locking, rounded limits and seeded purchase catalog. `V10` adds an account/date index for paginated statements. `V11` adds persistent public-demo quotas; `V12` adds temporary demo accounts and their expiry constraints. `V13` adds the zero-initialized internal reserve balance and two ledger types (see [Reserve API](RESERVE_API.md)).

**Not persisted on purpose:** movement authorization tokens, pending WebAuthn challenges, HTTP sessions and login-throttle counters stay in memory. A restart invalidates them, and the user signs in and confirms again.

## Login, session and authorization

> **Local simulator, not a production auth system.** E-mails are internal identifiers (`…@nimbo.com`, older `…@nimbo.test`), nothing is ever sent (no e-mail, no OTP, no password reset), and passwords are test passwords. The controls below are real Spring Security mechanisms, but this is a local security review, not a formal penetration test or production certification. The demo runs locally with test credentials.

- **Registration** (`POST /auth/register`) creates the account and its login in **one transaction**; a duplicate or racing e-mail leaves no orphan account. The e-mail is trimmed and lower-cased, with a local part of up to 40 characters and the internal `@nimbo.com` or legacy `@nimbo.test` suffix. The UI suggests the first name as the address; the local part is editable. Name: 2–60 letters (space, `'`, `.`, `-`). The **password** (separate from the 6-digit movement PIN) needs 8–16 characters for new registrations (older passwords remain valid for login) and at most **72 UTF-8 bytes** (the bcrypt limit, so nothing is silently truncated), no control characters, not only digits, not equal to the e-mail. The client checks the same rules (`frontend/src/credentials.ts`), but the server decides.
- **Password storage.** `DelegatingPasswordEncoder` with bcrypt (random salt per hash, cost **12**; `nimbo.auth.bcrypt-strength`, tests use 4). Only `{bcrypt}…` is stored. Passwords travel only in JSON bodies; request records mask them in `toString()` and they are never logged or returned.
- **Login** (`POST /auth/login`) goes through `AuthenticationManager` → `DaoAuthenticationProvider`, which also hashes for unknown e-mails (timing). Every failure, including an unknown e-mail or an out-of-bounds password, returns the same `401 INVALID_CREDENTIALS`; a taken e-mail at registration returns a generic `409 REGISTRATION_REJECTED`.
- **Session.** Server-side `HttpSession`, cookie `NIMBO_SESSION` with `HttpOnly`, `SameSite=Strict`, `Path=/`, cookie-only tracking (no `;jsessionid` in URLs), idle timeout **30 min** (`nimbo.auth.session-timeout`). `Secure` is off by default because the demo runs on `http://localhost`; set `NIMBO_COOKIE_SECURE=true` when served over HTTPS. Since the login is a custom JSON endpoint, the controller explicitly applies the session strategy (`ChangeSessionIdAuthenticationStrategy` → new session id, **session fixation protection**; `CsrfAuthenticationStrategy` → new CSRF token) and saves the context with `HttpSessionSecurityContextRepository.saveContext`. `POST /auth/logout` invalidates the session, clears the context and deletes the cookie. `GET /auth/me` returns `{accountId, email, holderName}` and is how the app restores a session on reload.
- **CSRF.** Required on **every** mutation, including register, login and logout. `GET /auth/csrf` returns `{headerName: "X-CSRF-TOKEN", token}` (masked per response with the XOR handler, stored in the session). The token is accepted **only from the header**, never from a `_csrf` query or form parameter. The React app keeps it in memory only (not `localStorage`, not the URL), refetches it after login/logout, and retries once on `CSRF_INVALID`.
- **Authorization is deny-by-default.** `WebSecurityConfig` lists every allowed method + path; anything else (unknown routes, trailing slashes, wrong methods, `PATCH`, malformed ids) gets `403` with no data. Every `/accounts/{accountId}/…` route — balance, statement, deposits, withdrawals, Pix keys (list/register/random/remove), Pix lookup and transfer, PIN, movement authorization and all WebAuthn routes — uses `AccountOwnerAuthorization`: the path id must equal the signed-in user's account. The legacy `POST /transfers` requires a session and checks that **`fromAccountId`** is the caller's account (the recipient can be any account). `POST /pix/demo-recipients` requires a session and creates a recipient-only account with no login.
- **Responses.** Anonymous → `401 AUTHENTICATION_REQUIRED` (JSON, no redirect). Signed in but not the owner (whether or not the account exists) → `403 ACCESS_DENIED` with no account id in the body. Missing/stale CSRF → `403 CSRF_INVALID`. Spring Security's `Cache-Control: no-cache, no-store`, `X-Content-Type-Options`, `X-Frame-Options: DENY` and `Referrer-Policy: no-referrer` are on every response; malformed paths (encoded slash, `..`, `//`, `;jsessionid`, `%00`) are refused with `400`/`403` before any handler (`StrictHttpFirewall` plus the allowlist; covered by `AuthHardeningTest`).
- **Throttling** (`LoginThrottle`, in memory). Each attempt is **reserved atomically before** the password is checked, so parallel requests cannot slip past the limit; a successful login gives its reservation back. Defaults: 5 failures per e-mail (known or unknown) lock that e-mail for 15 min; 50 failures per client address in the same window; 20 registrations per client address per hour. Answers are `429 LOGIN_THROTTLED` / `REGISTRATION_THROTTLED` with `Retry-After`. Tracked keys are capped (10 000, least recently used evicted) to bound memory.
- **Session-bound confirmations.** Movement tokens (PIN/device) and pending WebAuthn challenges are also bound to a random per-session scope (renewed on every login). A token or challenge is refused (`AUTHORIZATION_INVALID` / `WEBAUTHN_CHALLENGE_INVALID`) in another session, after logout or after signing in again; all previous checks (single use, expiry, exact operation) are unchanged. Tokens are never logged.
- **Legacy accounts.** Accounts created by the old open `POST /accounts` remain in the database untouched, but they have no login row, so **nobody can sign in to them**, and knowing their UUID gives no access (no route lets a session claim an existing account). `POST /accounts` now returns `410 ACCOUNT_CREATION_MOVED` and creates nothing. The web app deletes the old `nimbo.account` id from `localStorage` on startup and explains that old test accounts cannot be recovered. Pix contacts are now stored per signed-in account (`nimbo.pixContacts.<accountId>`); the old global list is removed.

| Method | Path | Body | Success |
|---|---|---|---|
| `GET` | `/auth/csrf` | – | `200`, `{"headerName","token"}` |
| `POST` | `/auth/register` | `{"email","holderName","password","passwordConfirmation"}` | `201`, session user, new session cookie |
| `POST` | `/auth/login` | `{"email","password"}` | `200`, session user, new session id |
| `POST` | `/auth/guest` | `{}` | `201`, isolated temporary session, absolute 30-minute expiry |
| `GET` | `/auth/me` | – | `200`, `{"accountId","email","holderName"}` and `guestExpiresAt` for a guest |
| `POST` | `/auth/logout` | – | `204`, session invalidated |

## Web interface

The responsive React + TypeScript application lives in `frontend/`. It calls the local Spring API through Vite's development proxy; it authenticates local test accounts and never handles real money.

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

Open http://127.0.0.1:5173 and choose **Criar conta de teste** (name, suggested internal address based on the first name ending in `@nimbo.com` and a test password), or **Entrar** with an existing test account. Create a recipient account in the transfer flow to try transfers. All balances and transaction histories are kept by the backend in PostgreSQL and survive restarts; the login session does not survive an API restart (sign in again).

```bash
npm test                 # frontend unit and component tests (integration tests are skipped here)
npm run build            # TypeScript check and production build
npm run test:integration # 14 real API tests; use the isolated instance described below
```

**Isolated instance for experiments** (does not touch the default 8080/5173 or `nimbo_demo`): point the API at a separate database and ports. The integration test registers many accounts from one address, so raise the registration limit for that instance only.

```bash
# API on 8085 with a separate database (must already exist on your local PostgreSQL)
java -jar target/nimbo-bank-0.0.1-SNAPSHOT.jar --server.port=8085 \
  --spring.datasource.url=jdbc:postgresql://127.0.0.1:55432/nimbo_auth_test \
  --nimbo.security.webauthn.origins=http://localhost:5177 \
  --nimbo.simulation.test-fixtures=true \
  --nimbo.auth.max-registrations-per-client=1000
# Vite on 5177 proxying to it, then the live tests
cd frontend
NIMBO_WEB_PORT=5177 NIMBO_API=http://localhost:8085 npm run dev
NIMBO_WEB=http://127.0.0.1:5177 npm run test:integration
```

In Node there is no browser cookie store, so `integration.test.ts` keeps one cookie + CSRF token per fictitious user (a test-only "browser") and sends each call with the session of the account in the path. The fixture mode is enabled only at server startup on a local database ending in `_test`; it cannot be enabled by a request.

### Screens

The layout is mobile-first and checked at 320 px and 430–440 px wide (large phones such as the iPhone 16 Pro Max); on a desktop it is shown as a centred column. The visual identity is Nimbo's own: mist white, night-blue text, soft fog blue, green only for success.

- **Home.** A top bar with the Nimbo logo and profile avatar that stays pinned while scrolling (opaque, below the notch safe area). Greeting with the fictitious holder name, a light balance card with a show/hide toggle (remembered in this browser), a refresh button; the account id is in the profile. A fixed bottom navigation links Home, Pix, Credit, Statement and Menu, and is hidden during transfers and other focused flows. The hidden balance uses the closed-eye Nimbo cloud mark. Main actions: **Pix** (opens the Pix area), **Transferir** (goes straight to the transfer by key), **Receber**. Then the latest four entries, with the full paginated statement available separately, and implemented credit products for card limits, simulated purchases/invoices, loans and Nimbo Score. Nimbo Reserva supports saving and redeeming the account’s own simulated funds. At desktop widths, a horizontal navigation and two-column dashboard replace the mobile layout; focused confirmation flows remain narrow for readability. *Meu perfil* stores an optional photo and display nickname only in this browser, per test account. The nickname is not the account holder name. Switch account returns to the entry screen; sign out clears the remembered account ID. Account closure is marked as upcoming.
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

The default local configuration is not safe to expose directly. An authorized public demonstration uses the separate isolated, HTTPS-only configuration described in the [deployment guide](DEPLOYMENT.md) and [security controls](SECURITY.md); never expose the development API or database.

### Movement confirmation (test PIN and device biometrics)

> **Demo only.** Every route below requires the account owner's session (see [Login, session and authorization](#login-session-and-authorization)); the PIN is a second, per-operation check on top of it. The movement PIN is a *fictitious 6-digit test PIN* for this simulator, never a real bank or phone password. PIN hashes, failure counters, locks and registered device public keys are stored in PostgreSQL, so a restart neither lets someone create a new PIN nor clears a lock. Tokens and pending device challenges are short-lived and in memory only, so a restart invalidates them on purpose. Nothing here is a production guarantee.

- **Pix flow.** Key → amount → review → **Continuar** → *Confirme o Pix*: the masked 6-digit PIN field and **Confirmar Pix**. If the account has no PIN yet, the screen explains it and lets the user create and repeat a fictitious PIN; afterwards the user still types the PIN and taps **Confirmar Pix** — nothing is sent automatically. A wrong PIN stays on the screen (field cleared, attempts left). Only after the server issues the authorization does the existing `ProcessingScreen` run, and the blue/red result still comes from the API response.
- **Profile → Segurança** creates the PIN, changes it (current PIN required; there is no PIN reset) and manages the device.
- **"Usar biometria do aparelho"** appears only when `PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()` is true, the page is a secure context and its host equals the configured RP ID, and a device was registered in *Segurança* (with an explicit tap and the current PIN; no passkey is ever created automatically). The OS may ask for Face ID, a fingerprint or the device's own PIN/password. Cancel or failure returns to the PIN and never resends the Pix. Browsers without support keep using the PIN.

**Backend enforcement.** `POST /accounts/{id}/pix/transfers`, the legacy `POST /transfers` and `POST /accounts/{id}/withdrawals` require the `X-Nimbo-Authorization` header for a new movement. A matching idempotent replay returns the existing receipt without executing a new movement. The token is random (32 bytes, `SecureRandom`), single use, valid for 2 minutes and bound to the full operation: source account, type (`PIX`/`TRANSFER`/`WITHDRAWAL`), recipient (`toAccountId`, or Pix key type + canonical key + `keyId`), integer amount and normalized description. It is consumed atomically (compare-and-set) before the balance is touched; a missing, unknown, expired, reused or mismatched token is refused with no balance or statement change, and a mismatched token is burned. Malformed requests (invalid amount, missing `keyId`, unknown account) are refused before the token is spent. Since the login milestone the token is also bound to the session that requested it. Deposits, `GET /accounts/{id}`, statements and Pix key management need the owner's session but no token. The `Account` domain class itself has no PIN logic; the controllers enforce it.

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
# Uses the alice.jar session and csrf() helper from the API example below.
curl -s -b alice.jar -X POST localhost:8080/accounts/$ALICE/security/pin -H "X-CSRF-TOKEN: $(csrf alice.jar)" \
     -H 'Content-Type: application/json' -d '{"pin":"246810","pinConfirmation":"246810"}'
TOKEN=$(curl -s -b alice.jar -X POST localhost:8080/accounts/$ALICE/security/authorizations -H "X-CSRF-TOKEN: $(csrf alice.jar)" \
     -H 'Content-Type: application/json' \
     -d '{"pin":"246810","operation":{"type":"WITHDRAWAL","amountCents":2500}}' | sed 's/.*"token":"\([^"]*\)".*/\1/')
curl -s -b alice.jar -X POST localhost:8080/accounts/$ALICE/withdrawals -H "Idempotency-Key: $(uuidgen)" -H "X-CSRF-TOKEN: $(csrf alice.jar)" \
     -H 'Content-Type: application/json' -H "X-Nimbo-Authorization: $TOKEN" -d '{"amountCents": 2500}'
```

Pix shows a neutral animated cloud for at least three seconds and until the API responds. Test credit stays on the review screen while the request is pending, with no artificial delay. A blue wave and a smiling cloud appear only after a successful API response, and a red wave with the sad cloud appears for failure or uncertainty. Reduced-motion preferences are respected.

## API

### Recovering a Pix after a lost response

`GET /accounts/{id}/movements/{requestId}` queries the original `Idempotency-Key` for the signed-in account without confirming or sending another transfer. It returns `{"status":"COMPLETED","receipt":{…}}` for a committed operation or `{"status":"UNCONFIRMED","receipt":null}` if no committed result is visible. Unconfirmed is not proof of failure; an original request can still be in progress.

The web interface remembers pending Pix identifiers and attempt timestamps locally (not keys, amounts, descriptions, PINs or authorization tokens). The result screen and Pix hub can query the pending receipt, including after a page reload. A confirmed lookup clears the outstanding identifier, so a new intentional payment with the same details can get a new request key. The statement also opens read-only receipts from existing entries.


All amounts are integer cents in JSON numbers (`"amountCents": 1050` means R$ 10,50). Every route needs a session, every mutation needs the CSRF header, every monetary movement requires an `Idempotency-Key` UUID, and `{id}` must be the signed-in user's account (see [Login, session and authorization](#login-session-and-authorization)).

| Method | Path | Body | Success |
|---|---|---|---|
| `POST` | `/accounts` | – | `410 ACCOUNT_CREATION_MOVED` (use `POST /auth/register`) |
| `GET` | `/accounts/{id}` | – | `200`, the balance in cents as a bare number |
| `POST` | `/accounts/{id}/deposits` | `{"amountCents": 10000}` | Disabled in the app; test fixtures only |
| `POST` | `/accounts/{id}/withdrawals` | `{"amountCents": 2500}` | `200`, the statement entry |
| `POST` | `/transfers` | `{"fromAccountId": "…", "toAccountId": "…", "amountCents": 3000}` | `200`, the debit entry on the source account |
| `GET` | `/accounts/{id}/statement` | – | `200`, balance plus every entry, oldest first |
| `GET` | `/accounts/{id}/statement/page?limit=50` | – | `200`, balance plus a bounded ledger page and nextCursor |

### Bounded statement reads

The web app retrieves only the four latest entries for the home screen and 50 at a time for the statement. The paginated API accepts `limit` (1–100, default 50), an optional `before` cursor (the oldest transaction UUID in the previous page), `from` (inclusive ISO instant), `until` (exclusive ISO instant), and `q` (up to 200 characters). Date filters use local calendar days in the UI. Search ignores Portuguese accents and case and matches every word against the labels, copied counterparty details, Pix key, or description **before** limiting the result. No full-table count is required to show a page.

Each response returns the account holder, current balance, transactions in chronological order within the page, and `nextCursor` (null at the end). A new transaction cannot shift an existing cursor as it would an OFFSET page. The cursor is resolved only within the authenticated account. The balance and ledger window retain the same REPEATABLE READ snapshot. The original unbounded endpoint remains available for compatibility and reconciliation, but the browser does not call it on ordinary navigation. The ledger's account/entry index supports keyset reads, and V10 adds an account/date index to support date ranges.

### Example session

```bash
# Cookie jar por usuário + token CSRF lido de /auth/csrf (sem jq: só sed).
csrf() { curl -s -b "$1" -c "$1" localhost:8080/auth/csrf | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
signup() { # $1 = cookie jar, $2 = e-mail fictício
  curl -s -b "$1" -c "$1" -X POST localhost:8080/auth/register -H "X-CSRF-TOKEN: $(csrf "$1")" \
       -H 'Content-Type: application/json' \
       -d "{\"email\":\"$2\",\"holderName\":\"Lia Cirro\",\"password\":\"NuvemTeste42!\",\"passwordConfirmation\":\"NuvemTeste42!\"}" \
  | sed 's/.*"accountId":"\([^"]*\)".*/\1/'
}
ALICE=$(signup alice.jar alice@nimbo.test)
BOB=$(signup bob.jar bob@nimbo.test)

# Every new account already has an assigned opening balance.
curl -s -b alice.jar localhost:8080/accounts/$ALICE/statement
# The first entry has type INITIAL_BALANCE and its amount equals the opening balance.

# Saídas exigem um token de confirmação (ver "Movement confirmation" acima).
curl -s -b alice.jar -X POST localhost:8080/accounts/$ALICE/withdrawals -H "Idempotency-Key: $(uuidgen)" -H "X-Nimbo-Authorization: $TOKEN" \
     -H "X-CSRF-TOKEN: $(csrf alice.jar)" -H 'Content-Type: application/json' -d '{"amountCents": 2500}'

curl -s -b alice.jar -X POST localhost:8080/transfers -H "Idempotency-Key: $(uuidgen)" -H "X-Nimbo-Authorization: $TOKEN2" \
     -H "X-CSRF-TOKEN: $(csrf alice.jar)" -H 'Content-Type: application/json' \
     -d "{\"fromAccountId\":\"$ALICE\",\"toAccountId\":\"$BOB\",\"amountCents\":3000}"
# {"transactionId":"…","type":"TRANSFER_OUT","amountCents":3000,"balanceAfterCents":94500,
#  "counterpartyAccountId":"<BOB>","timestamp":"…"}

curl -s -b bob.jar localhost:8080/accounts/$BOB      # opening balance + 3000
curl -s -b alice.jar localhost:8080/accounts/$BOB    # 403 ACCESS_DENIED: not Alice's account

curl -s -b alice.jar localhost:8080/accounts/$ALICE/statement
# {"accountId":"<ALICE>","balanceCents":4500,"transactions":[
#   {"type":"DEPOSIT","amountCents":10000,"balanceAfterCents":10000,…},
#   {"type":"WITHDRAWAL","amountCents":2500,"balanceAfterCents":7500,…},
#   {"type":"TRANSFER_OUT","amountCents":3000,"balanceAfterCents":94500,"counterpartyAccountId":"<BOB>",…}]}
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

Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem documents with a stable `code`:

```bash
curl -s -b bob.jar -X POST localhost:8080/accounts/$BOB/withdrawals -H "Idempotency-Key: $(uuidgen)" -H "X-CSRF-TOKEN: $(csrf bob.jar)" \
     -H "X-Nimbo-Authorization: $BOB_TOKEN" -H 'Content-Type: application/json' -d '{"amountCents": 999999}'
# {"type":"about:blank","title":"Unprocessable Entity","status":422,
#  "detail":"Insufficient funds: balance is 3000 cents, requested 999999.",
#  "code":"INSUFFICIENT_FUNDS", …}
```

| Status | `code` | When |
|---|---|---|
| 400 | `IDEMPOTENCY_KEY_REQUIRED` | missing or invalid movement UUID |
| 409 | `IDEMPOTENCY_CONFLICT` | key reused with different movement details |
| 400 | `INVALID_AMOUNT` | `amountCents` missing, `null`, zero or negative |
| 400 | `MALFORMED_REQUEST` | invalid JSON, fractional or string amount (`10.5`, `"100"`), amount above `2147483647`, invalid UUID in the body (including `keyId`), unknown Pix key type |
| 400 | – | `fromAccountId`/`toAccountId` missing |
| 400 | `INVALID_EMAIL` / `INVALID_NAME` / `INVALID_PASSWORD` / `PASSWORD_CONFIRMATION_MISMATCH` | registration data outside the rules |
| 401 | `AUTHENTICATION_REQUIRED` | no session, expired session or logged out |
| 401 | `INVALID_CREDENTIALS` | wrong e-mail or password (same answer for both) |
| 403 | `ACCESS_DENIED` | the `{id}` in the path (existing or not, or not a UUID) or `fromAccountId` is not the caller's account; unknown route or method |
| 403 | `CSRF_INVALID` | mutation without a valid `X-CSRF-TOKEN` for this session |
| 409 | `REGISTRATION_REJECTED` | e-mail cannot be used (does not say why) |
| 410 | `ACCOUNT_CREATION_MOVED` | legacy `POST /accounts` |
| 429 | `LOGIN_THROTTLED` / `REGISTRATION_THROTTLED` | too many attempts; `retryAfterSeconds` and `Retry-After` |
| 400 | `INVALID_PIX_KEY` / `AMBIGUOUS_PIX_KEY` | Pix key in a wrong format, or 11 digits that need `type` (CPF or phone) |
| 400 | `INVALID_DESCRIPTION` | Pix description over 140 characters or with control characters |
| 400 | `PIX_KEY_ID_REQUIRED` | Pix transfer without the `keyId` from the lookup |
| 404 | `ACCOUNT_NOT_FOUND` | the `toAccountId` of a legacy transfer does not exist |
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

GitHub Actions runs the backend suite against an isolated PostgreSQL 16 service, the frontend tests and production build, and full-stack tests through the Vite proxy on every branch push and pull request targeting main.

`mvn test` runs backend tests against a **real PostgreSQL test database**, with no mocks and no in-memory substitute. Point the same three variables at a database whose name ends in `_test`:

```bash
export NIMBO_DB_URL=jdbc:postgresql://127.0.0.1:55432/nimbo_test
export NIMBO_DB_USER=nimbo
export NIMBO_DB_PASSWORD=...   # your local secret
mvn clean test
```

`TestDatabaseGuard` (test classpath only) aborts the run before any connection unless the URL is `127.0.0.1`/`localhost` and the database name ends in `_test`, so Flyway and the tests never touch `nimbo_demo` or another PostgreSQL. The tests never drop, truncate or delete data. Each test creates fresh accounts and random synthetic Pix values, so runs can be repeated on the same database.

There is no security bypass, test profile or mock user: `TestUsers` registers real users through `POST /auth/register` with a real CSRF token, and every MockMvc request is sent with the session of the account in its path (or of `fromAccountId`); `LiveApi` does the same over real HTTP with cookies. Tests use bcrypt cost 4 and very high per-client limits (test properties only).

- `AuthApiTest` (29): registration and validation, duplicate and racing e-mails without orphan accounts, legacy `POST /accounts` = 410, login with session-id rotation, generic errors, throttling (controlled clock), CSRF required on register/login/logout/every mutation (header only, `_csrf` query refused), `401` on every route without a session, `403` on every route and on `/transfers` with another user's session, legacy transfer to any recipient, legacy/orphan accounts not claimable, demo recipients unreadable, logout, no-cache headers.
- `AuthSessionHttpTest` (4, real Tomcat): cookie attributes (`HttpOnly`, `SameSite=Strict`, no `Secure` on http), fixation protection, logout invalidates the server session, idle expiry.
- `AuthHardeningTest` (5): only allowlisted method + path pairs are reachable (unknown routes, trailing slash, wrong method, not-a-UUID), malformed paths, 20 parallel wrong passwords → exactly 5 `401` + 15 `429`, movement token and WebAuthn challenge refused in another session / after logout / after re-login, no token, password or CSRF token in the logs.
- `AuthLimitsTest`, `CredentialsAndThrottleUnitTest`: per-client limits, credential rules, and 64 threads racing the throttle (exactly the limit gets through).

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
- `MovementIdempotencyTest`: repeated and concurrent requests, original receipts, independent accounts, changed intent conflicts, failed movement rollback, and Pix replay after key removal.
- `AccountApiTest`: the HTTP API through Spring MVC, including the retired `POST /accounts` (410) and authenticated `GET /accounts/{id}`, every error status above, and statements.
- `ConcurrentHttpTransfersTest`: concurrent transfers against a real embedded Tomcat on a random port.
- `PixKeysTest`, `PixKeyRegistryTest`, `PixApiTest`: Pix key formats, the key registry, lookup and transfer by key, including a missing `keyId` and keys removed and registered again by another account or by the same one (new `keyId` each time). The registry tests run on PostgreSQL: concurrent registration of one value has one winner, 80 parallel registrations never exceed five keys, the `UNIQUE` constraint refuses a direct duplicate `INSERT`, and a taken value inside a transaction does not force a rollback.
- `PixKeyRaceTest`: a key keeps changing owner while 8 threads look it up and pay; every cent must reach the holder shown by its own lookup.

## Project scope

Nimbo is an educational financial simulator using fictional accounts and balances, not a production bank or a real Pix integration. Public demonstrations must use only synthetic data and the restricted deployment configuration.

## Tech stack

Java 21, Spring Boot 4.2.1 (Spring MVC, Spring Security 7.2, Spring Data JPA/Hibernate), PostgreSQL 16, Flyway, Maven, JUnit 5 + AssertJ + Spring MockMvc + spring-security-test.

Dependency versions are managed through Maven BOM properties and verified in the build. React, TypeScript, Vite and Vitest power the web interface, with Lucide icons, `qrcode` for generating and `jsqr` for reading simulated QR Codes.

### Opening balances and test fixtures

Registration picks an integer amount in cents from 50,000 to 3,000,000 inclusive. The initial ledger entry and sign-in are persisted in the same transaction. Existing balances and entries are unchanged. Manual test credit is disabled in normal operation. Automated scenarios explicitly enable `--nimbo.simulation.test-fixtures=true` on a local PostgreSQL database whose name ends in `_test`; these use zero starting balances and the legacy deposit endpoint for repeatable assertions.
