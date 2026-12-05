# Payment Authorization Engine

[![CI](https://github.com/mariaclara31/payment-authorization-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/mariaclara31/payment-authorization-engine/actions/workflows/ci.yml)

A project implementing the core of a banking system — accounts, transactions,
and transfers — exposed through a REST API. Built to demonstrate clean architecture,
domain modeling, concurrency control, idempotent writes, and solid testing practices
in Java.

## Overview

The system allows opening accounts, depositing, withdrawing, transferring funds
between accounts, and checking balances. The emphasis is not on the features
themselves but on *how* they were built: separation of concerns, immutability where
it makes sense, dependency inversion, safe behavior under concurrent writes,
idempotent money movements, and a test suite that covers everything from the domain
to the web layer.

## Stack

- **Java 25**
- **Spring Boot 4.1** (Spring Framework 7)
- **Spring Data JDBC** with **PostgreSQL 17**
- **Flyway** for schema migrations
- **Maven** as the build tool
- **JUnit 5** and **Mockito** for testing
- **MockMvc** and **RestTestClient** for web-layer tests
- **Testcontainers** for database tests against a real PostgreSQL
- **Docker Compose** for local development
- **GitHub Actions** for continuous integration

## Architecture

The project follows a layered architecture influenced by Domain-Driven Design. The
core principle is the **dependency rule**: outer layers depend on inner layers,
never the other way around.

```mermaid
flowchart TD
    config["config — composition root<br/><small>BeanConfiguration wires TransactionService</small>"]
    api["api<br/><small>controllers, dto, exception handler</small>"]
    service["service<br/><small>TransactionService: transactions, retry, idempotency</small>"]
    domain["domain — core<br/><small>Account, Transaction, IdempotencyKey, exceptions</small>"]
    repository["repository<br/><small>Account, Transaction, IdempotencyKey repositories</small>"]

    api -->|depends on| service
    service -->|depends on| domain
    service -->|depends on| repository
    repository -->|depends on| domain
    config -.->|wires| service

    classDef core fill:#EEEDFE,stroke:#534AB7,color:#26215C
    classDef web fill:#E6F1FB,stroke:#185FA5,color:#042C53
    classDef svc fill:#E1F5EE,stroke:#0F6E56,color:#04342C
    classDef repo fill:#FAECE7,stroke:#993C1D,color:#4A1B0C
    classDef cfg fill:#F1EFE8,stroke:#5F5E5A,color:#2C2C2A

    class domain core
    class api web
    class service svc
    class repository repo
    class config cfg
```

### Package structure

    com.paymentengine
    ├── Application            Spring Boot entry point
    ├── config                 composition root (BeanConfiguration)
    ├── api                    HTTP boundary
    │   ├── controller         AccountController, TransactionController,
    │   │                      GlobalExceptionHandler, RequestFingerprint
    │   └── dto                request/response objects
    ├── domain                 business core
    │   ├── model              Account, Transaction, IdempotencyKey,
    │   │                      TransactionCollection, enums
    │   └── exception          domain exception hierarchy
    ├── repository             Spring Data JDBC repositories
    └── service                TransactionService (use-case orchestration)

### Design decisions

- **`Account` and `Transaction` are separate aggregates.** `Account` holds only its
  own state (id, customer, balance, version). `deposit` and `withdraw` return the
  resulting `Transaction`, and the service persists it through
  `TransactionRepository`. Loading an account never drags its full history along.
- **Repositories are Spring Data JDBC interfaces.** Domain classes carry light
  mapping annotations (`@Table`, `@Id`, `@Version`) and implement `Persistable`,
  because ids are generated in the constructor. This is a deliberate trade-off:
  less code than a hand-written adapter, at the cost of the domain knowing about
  the persistence mapping.
- **`TransactionService` is wired in `BeanConfiguration`,** not annotated as a
  Spring bean, and uses `TransactionTemplate` instead of `@Transactional`.
  `@Transactional` only works when Spring proxies the bean; `TransactionTemplate`
  behaves the same whether the service is built by Spring or by hand in a test.
- **`config` is the composition root,** the single place that decides how the
  service is assembled.

## Concurrency and consistency

- **Atomicity.** Each write operation runs in one database transaction. A transfer
  saves two accounts and two transaction records; either all four are committed or
  none are.
- **Optimistic locking.** `Account` has a `@Version` column. If two operations
  modify the same account concurrently, the second write is rejected with an
  `OptimisticLockingFailureException` instead of silently overwriting the first.
- **Retry.** On a version conflict, the service re-runs the whole operation in a
  fresh transaction, re-reading the account, up to 20 attempts.
- **HTTP mapping.** If retries are exhausted, the API responds `409 Conflict`.

What the tests verify:

- `AccountOptimisticLockingTest` — the version increments on each update, and a
  stale write is rejected.
- `TransactionServiceConcurrencyTest` — 10 threads withdraw 20.00 each from an
  account holding 100.00. Exactly 5 succeed, the final balance is 0.00, and there is
  one transaction record per successful withdrawal. Run 10 times in a row without
  failures.

What they do not verify: behavior across multiple application instances (the
tests use one JVM against one PostgreSQL instance), and the retry limit under
sustained heavy contention. The retry is immediate, with no backoff.

## Idempotency

Deposits, withdrawals, and transfers require an `Idempotency-Key` header (1 to 100
characters). Retrying a request with the same key does not apply it twice.

- **Storage.** Keys live in an `idempotency_keys` table: the key (primary key), a
  SHA-256 fingerprint of the request, the id of the resulting transaction, and a
  timestamp.
- **Same transaction as the operation.** The key is recorded in the same database
  transaction that applies the operation, so both commit together or neither does.
  The check happens inside each retry attempt.
- **Replay.** A known key with the same fingerprint returns the stored transaction
  with the original status (`201` for deposits and withdrawals, `200` for
  transfers).
- **Key reuse.** A known key with a different fingerprint is rejected with
  `422 Unprocessable Content`.
- **Fingerprint.** Built from the method, the route, and the canonical request
  fields (amounts are normalized, so `100.0` and `100.00` match), not from the raw
  JSON body.
- **Business failures do not consume the key.** If an operation fails (for example,
  insufficient balance), the transaction rolls back, key included, and the same key
  can be used again.
- **Transfers** record the withdrawal transaction as the result of the key.

What the tests verify:

- Replay with the same key applies the operation once, for deposits and transfers.
- A different fingerprint with the same key is rejected without side effects.
- `IdempotencyConcurrencyTest` — 10 threads send the same deposit with the same
  key. Exactly one deposit is applied, and all 10 requests return the same
  transaction. Run 10 times in a row without failures.

What they do not verify: that the primary key on the idempotency table is what
resolves the race. With the same key, requests also target the same account, so the
account's version check probably serializes them first. The unique key is a second
safeguard that these tests do not isolate.

## Database

The schema lives in Flyway migrations under `src/main/resources/db/migration`. The
application and the tests run the same migrations, so there is a single source of
truth for the schema. An applied migration is never edited; every change is a new
version.

- **Plain `snake_case` identifiers,** matching how PostgreSQL folds unquoted names.
- **Invariants enforced by the database as well as the domain:** a balance cannot be
  negative, an amount must be positive, and every idempotency key points to an
  existing transaction.
- **Indexes** on `transactions.account_id` (PostgreSQL does not index foreign keys
  automatically) and on `accounts.customer_id`.
- **Timestamps are `TIMESTAMPTZ`,** mapped to `Instant` in the domain. A
  `LocalDateTime` has no offset, which makes a stored time ambiguous for auditing.
  PostgreSQL keeps microseconds and rounds anything finer, so the domain truncates to
  microseconds before saving; a round-trip test checks that the stored value is
  identical. In JSON, timestamps are UTC and end with `Z`.

## Request flow

The path of a deposit, from HTTP to persistence and back:

```mermaid
flowchart TD
    req["POST /accounts/{id}/deposits<br/><small>Idempotency-Key header, JSON body: amount</small>"]
    ctrl["TransactionController<br/><small>validates input, computes request fingerprint</small>"]
    svc["TransactionService.deposit<br/><small>transaction + retry on conflict</small>"]
    check{"key already recorded?"}
    replay["return stored transaction"]
    dom["Account.deposit<br/><small>business rule, creates Transaction</small>"]
    repo["save account, transaction and key<br/><small>commit</small>"]
    resp["201 Created<br/><small>TransactionResponse as JSON</small>"]

    req --> ctrl --> svc --> check
    check -->|yes, same fingerprint| replay --> resp
    check -->|no| dom --> repo --> resp
```

The business rule (validating the amount, changing the balance) lives in `Account`,
not in the service or the controller. The controller translates HTTP and computes
the fingerprint; the service orchestrates and owns the transaction boundary.

## API endpoints

| Method | Route                        | Description               | Idempotency-Key | Success status |
|--------|------------------------------|---------------------------|-----------------|----------------|
| POST   | `/accounts`                  | Open an account           | not used        | 201 Created    |
| GET    | `/accounts/{id}`             | Get an account            | not used        | 200 OK         |
| POST   | `/accounts/{id}/deposits`    | Deposit into an account   | required        | 201 Created    |
| POST   | `/accounts/{id}/withdrawals` | Withdraw from an account  | required        | 201 Created    |
| POST   | `/transfers`                 | Transfer between accounts | required        | 200 OK         |

### Error mapping

Errors are translated into HTTP statuses by the `GlobalExceptionHandler`, with a
consistent `ErrorResponse` body:

| Situation                       | Exception                               | Status                    |
|---------------------------------|-----------------------------------------|---------------------------|
| Account not found               | `AccountNotFoundException`              | 404 Not Found             |
| Insufficient balance            | `InsufficientBalanceException`          | 422 Unprocessable Content |
| Invalid transaction             | `InvalidTransactionException`           | 422 Unprocessable Content |
| Key reused with another request | `IdempotencyKeyReuseException`          | 422 Unprocessable Content |
| Concurrent modification         | `OptimisticLockingFailureException`     | 409 Conflict              |
| Missing or invalid header       | `MissingRequestHeaderException`         | 400 Bad Request           |
| Invalid input / same account    | validation / `IllegalArgumentException` | 400 Bad Request           |

### API design decisions

- **Transfer as its own resource** (`POST /transfers`) rather than a sub-resource of
  an account. A transfer is a symmetric operation between peers.
- **Deposit and withdrawal as sub-resources** (`/accounts/{id}/deposits`) because
  each belongs to a single account.
- **422 vs 400 vs 409** — `400` is a malformed request; `422` is a request that was
  understood but violates a business rule or reuses an idempotency key; `409` is a
  valid request that collided with a concurrent change and can be retried.

## Testing

- **Domain** — direct tests of `Account`, `Transaction`, and `TransactionCollection`.
- **Service (unit)** — Mockito, with the repositories mocked, including the
  idempotency paths.
- **Service (integration)** — against PostgreSQL, verifying persistence,
  transaction records, balance conservation, timestamp round trips, and idempotent
  replay.
- **Concurrency** — real threads against the database, for withdrawals and for
  repeated idempotent requests.
- **Web layer** — `AccountControllerTest` with **MockMvc** and
  `TransactionControllerTest` with **RestTestClient**, both exercising the
  `GlobalExceptionHandler`, including the `409`, `422`, and missing-header cases.
- **Fingerprint** — unit tests for `RequestFingerprint`.

### Database test infrastructure

All database tests share one PostgreSQL container, started once per JVM through
Testcontainers. Two annotations in `com.paymentengine.support` define how a test uses
it:

- `@PostgresDataJdbcTest` — each test runs in a transaction that is rolled back, so
  it leaves nothing behind.
- `@CommittingPostgresDataJdbcTest` — for tests where other threads must see the
  data. The test transaction is disabled, and every table is truncated after each
  test. Because the container is shared, `@DirtiesContext` would not reset it.

`TestAnnotationContractTest` checks that each annotation produces the expected
transactional behaviour. The concurrency tests follow the `concurrency-test` skill in
`.claude/skills`.

The suite has 116 tests and runs on every pull request through GitHub Actions.

## Running the project

Prerequisites: JDK 17 or higher and Docker. Maven is optional; the `./mvnw`
wrapper downloads it.

Compile and run the tests (Docker must be running, because the tests start a
PostgreSQL container):

    ./mvnw clean test

Start the application on port 8080:

    ./mvnw spring-boot:run

Spring Boot reads `compose.yaml`, starts PostgreSQL on port 55432, and connects to
it. Flyway creates the schema on first start. The container is stopped, not removed,
when the application stops, so data survives restarts; `docker compose down -v`
removes it.

The packaged jar does not include the Docker Compose support. To run it, provide a
datasource, for example with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`,
and `SPRING_DATASOURCE_PASSWORD`.

### Usage examples

Open an account:

    curl -X POST http://localhost:8080/accounts \
      -H "Content-Type: application/json" \
      -d '{"customerId": "customer-001"}'

Deposit (use the id returned above; the key is generated by the client):

    curl -X POST http://localhost:8080/accounts/{id}/deposits \
      -H "Content-Type: application/json" \
      -H "Idempotency-Key: 5f0c1c52-6d7e-4b6e-9c55-0d3a4f1a2b10" \
      -d '{"amount": 100.00}'

Sending the same request again returns the same transaction without depositing twice.

Check the balance:

    curl http://localhost:8080/accounts/{id}

Transfer between accounts:

    curl -X POST http://localhost:8080/transfers \
      -H "Content-Type: application/json" \
      -H "Idempotency-Key: 9a7d2e41-3b8c-4f0a-a1d6-7c2e5b9f4d03" \
      -d '{"sourceAccountId": "{id1}", "targetAccountId": "{id2}", "amount": 25.00}'

## Known limitations and next steps

- **Idempotency keys never expire,** so the table grows without bound. A retention
  policy or cleanup job is needed.
- **Keys are global,** not scoped per customer, because there is no authentication
  yet. In a real system the key would be unique per authenticated client.
- **`POST /accounts` is not idempotent.**
- **Retry without backoff.** Conflicts are retried immediately. Under heavy
  contention, exponential backoff with jitter would be more robust.
- **Single instance.** The concurrency tests run in one JVM. Behaviour with several
  application instances sharing the database is not tested.
- **No authentication or authorization.**