# Nimbo

Nimbo is a digital banking simulator. It is a personal project for studying backend development with Java and Spring Boot.

> Status: in development. The domain model is in place, and the REST API is the current work.

## What works today

- **Accounts with integer cents.** Balances are stored as `int` cents (`10_000` = R$ 100,00), which avoids floating-point rounding errors.
- **Validated operations.** `deposit`, `withdraw` and `transferTo` reject zero or negative amounts. A withdrawal or transfer larger than the balance is refused.
- **Safe transfers.** The destination is credited only after the source is debited. A refused transfer leaves both balances unchanged.
- **Account repository.** Each account gets a UUID. `AccountRepository` stores accounts in memory (`ConcurrentHashMap`) and finds them by ID.

## Stack

- Java 21
- Spring Boot 3.5 (Spring Web)
- Maven

## Running

```bash
mvn spring-boot:run
```

## Roadmap

- [ ] REST endpoints to create accounts, check balances and transfer money
- [ ] Transaction history (statement)
- [ ] Automated tests with JUnit
- [ ] Web interface with React and TypeScript
