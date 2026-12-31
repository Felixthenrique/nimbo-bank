# Nimbo

<img src="frontend/public/favicon.svg" alt="Nimbo — ícone da nuvem" width="88" height="88">

[![CI](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml)

A mobile-first digital banking simulator built with **Java, Spring Boot, React and TypeScript**. Nimbo explores how a banking application can handle transactions, persistence, authentication and a responsive user experience.

All accounts, balances, Pix payments and credit products are simulated. No real money or banking services are involved.

**[Open the live demo](https://nimbo.tfelix.dev)** — choose *Experimentar sem cadastro* to start an isolated 30-minute guest account without reusable credentials. Use only fictitious data.

## Features

- Account registration, sign-in, profile management and isolated 30-minute guest access without reusable credentials.
- Random simulated opening balance and transfers between accounts.
- Pix keys, QR codes, Copy and Paste, and recovery of unconfirmed payments.
- Paginated transaction history with date and text filters and reopenable receipts.
- Movement PIN, device confirmation with WebAuthn and transaction receipts.
- Virtual credit card, simulated purchases and invoices, loans and Nimbo Score.
- Nimbo Reserve: safe internal saving and redemption, separate from available funds.
- Responsive desktop workspace and mobile navigation.

## Engineering highlights

- **Financial consistency:** money is represented in integer cents; transfers update both balances and ledger entries atomically.
- **Concurrency:** PostgreSQL row locks prevent lost updates and overdraws during simultaneous movements.
- **Idempotency:** retrying the same operation returns the original receipt without debiting twice.
- **Security:** Spring Security sessions, account-level authorization, CSRF protection and operation-specific confirmation.
- **Credit engine:** risk-based scoring, card limits, installment purchases and loan offers with payment-capacity checks.
- **Persistence and quality:** Flyway migrations, real PostgreSQL integration tests and automated GitHub Actions checks.

## Tech stack

| Backend | Frontend | Database & tooling |
| --- | --- | --- |
| Java 21, Spring Boot 4.2.1, Spring Security, Spring Data JPA | React, TypeScript, Vite | PostgreSQL 16, Flyway, Maven, Docker Compose, GitHub Actions |

## Run locally

Requires Java 21, Maven, Node.js 24, npm and Docker with Compose.

**Backend (terminal 1):**

```bash
cp .env.example .env
# Set a local-only database password in .env.
docker compose --env-file .env up -d
set -a; source .env; set +a
mvn spring-boot:run
```

**Frontend (terminal 2):**

```bash
cd frontend
npm ci
npm run dev
```

Open [http://localhost:5173](http://localhost:5173) and create a test account.

## Tests

GitHub Actions runs backend, frontend and full-stack integration tests and the production build against an isolated PostgreSQL database.

The reserve release passed 688 local tests (333 backend, 341 frontend, 14 full-stack) and the production build.

[View CI runs](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml) · [Local test instructions](docs/TECHNICAL.md#tests)

## Documentation

- [Technical reference](docs/TECHNICAL.md) — setup, architecture, REST API, database schema and tests.
- [Backend walkthrough](docs/WALKTHROUGH.md) — design decisions and key implementation details.
- [Credit API](docs/CREDIT_API.md) — simulated card and loan contracts.
- [Reserve API](docs/RESERVE_API.md) — internal saving, redemption and balance invariants.
- [Docker demo deployment](docs/DEPLOYMENT.md) — run an isolated demo.
- [Security controls](docs/SECURITY.md) — scope, protections and public-demo constraints.
