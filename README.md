# Nimbo

Nimbo is a digital banking simulator built with Java 21 and Spring Boot. It reproduces the core of a bank account: opening accounts, depositing, withdrawing and transferring money between accounts. Every operation is checked by the backend before any balance changes.

The project is in development. The account model and the in-memory storage are done, and the REST API is being built on top of them. A web interface in React and TypeScript will consume that API.

## How it works

Each account receives a unique `UUID` when it is created and keeps its balance in integer cents (`10_000` = R$ 100,00). Using whole numbers instead of `double` avoids the rounding errors that floating point causes with money.

The `Account` class owns the business rules:

- `deposit` and `withdraw` reject zero or negative amounts, and a withdrawal larger than the balance is refused.
- `transferTo` refuses a missing destination or a transfer to the same account. It debits the source first and credits the destination only if the debit succeeded, so a transfer refused for insufficient funds leaves both balances unchanged.

`AccountRepository` is a Spring `@Repository` that stores accounts in a `ConcurrentHashMap` keyed by their `UUID`, so they can be saved and looked up by ID. `AccountController` is the entry point for the REST endpoints.

## Next steps

The API will expose endpoints to open an account, check its balance and transfer money, and it will keep a transaction history for each account so a statement can be shown. The business rules will be covered by JUnit tests. After the API, a React and TypeScript web interface will let users log in, see their balance and statement, and make transfers.

## Tech stack

Java 21, Spring Boot 3.5 (Spring Web) and Maven. React and TypeScript are planned for the frontend.

## Running

```bash
mvn spring-boot:run
```
