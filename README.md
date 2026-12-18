# Finance Control - Finance Service

**English** | [Português (Brasil)](README.pt-BR.md)

[![CI](https://github.com/Matheus22003/finance-control-finance-service/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Matheus22003/finance-control-finance-service/actions/workflows/ci.yml)

Microservice responsible for personal finance: income, expenses, categories, recurring transactions, budgets, goals, atomic conversions, monthly summaries, projections and historical reports. Within Finance Control, it is consumed only by the BFF.

## Place in the architecture

This service is internal: it neither issues nor validates JWT and must not be
accessed by clients. The [`finance-control-bff`](https://github.com/Matheus22003/finance-control-bff)
is the only public facade; this domain's database is isolated from the others.

```mermaid
flowchart LR
    Clients[Web and mobile] -->|HTTPS /api/v1| BFF[BFF: authentication and authorization]
    BFF -->|Internal HTTP + user identity| Finance[Finance Service]
    BFF -->|Internal HTTP| Debt[Debt Service]
    BFF --> BffDb[(BFF PostgreSQL)]
    Finance --> FinanceDb[(Finance PostgreSQL)]
    Debt --> DebtDb[(Debt PostgreSQL)]
```

Each service accesses only its own database. `X-Finance-Control-User-Id` is an
internal user scope header, not a credential; the network must prevent direct
client access to this service.

### Project map

| Repository | Role |
|---|---|
| [`finance-control-frontend`](https://github.com/Matheus22003/finance-control-frontend) | Angular web client |
| [`finance-control-mobile`](https://github.com/Matheus22003/finance-control-mobile) | Native Expo client |
| [`finance-control-bff`](https://github.com/Matheus22003/finance-control-bff) | Public API and aggregation |
| `finance-control-finance-service` | Income, expenses, categories, budgets, recurring transactions, goals and projections |
| [`finance-control-debt-service`](https://github.com/Matheus22003/finance-control-debt-service) | People, groups, debts and payments |
| [`finance-control-infra`](https://github.com/Matheus22003/finance-control-infra) | PostgreSQL, networks, Compose and deployment |
| [`finance-control-docs`](https://github.com/Matheus22003/finance-control-docs) | Contracts, architecture and operations |

Use the infrastructure repository's Compose setup to run the integrated service;
see `finance-control-docs` for public contracts.

### Current operating state (2026-12-18)

In the current zero-cost production topology, Finance Service runs on ZimaOS with its own isolated local PostgreSQL `17` database (`17.12`: `fc_finance`, without exposing host port `5432`). Neon is preserved intact only as a reserve and is not the active primary database. The service is consumed exclusively via the BFF by the Angular web client on Vercel and the internal Android APK `1.0.1` (`versionCode 6`, validated on Android on 2026-12-18).

## Stack

- Java `21`
- Spring Boot `4.0.3`
- Spring MVC
- Spring Data JPA with Hibernate
- PostgreSQL JDBC `42.7.10`
- Flyway `11.14.1`
- Spring Boot Actuator
- springdoc OpenAPI `3.0.3`
- Maven `3.9.12`
- Docker

## Endpoints

| Method | Path | Description |
|---|---|---|
| `GET` | `/health` | Application status |
| `GET` | `/health/liveness` | Process state in the Actuator liveness group |
| `GET` | `/health/readiness` | State of the Actuator readiness group |
| `GET` | `/api/v1/finance/incomes` | Lists income |
| `GET` | `/api/v1/finance/incomes/{id}` | Gets an income entry |
| `GET` | `/api/v1/finance/incomes/{id}/goal-allocations` | Details the goals and contributions consuming income |
| `POST` | `/api/v1/finance/incomes` | Creates income |
| `PUT` | `/api/v1/finance/incomes/{id}` | Updates income |
| `DELETE` | `/api/v1/finance/incomes/{id}` | Deletes income |
| `GET` | `/api/v1/finance/expenses` | Lists expenses |
| `GET` | `/api/v1/finance/expenses/{id}` | Gets an expense |
| `POST` | `/api/v1/finance/expenses` | Creates an expense |
| `PUT` | `/api/v1/finance/expenses/{id}` | Updates an expense |
| `DELETE` | `/api/v1/finance/expenses/{id}` | Deletes an expense |
| `POST` | `/api/v1/finance/transactions/{id}/conversion` | Atomically converts an income to an expense or vice versa (new ID created, source deleted) |
| `GET` | `/api/v1/finance/recurring-transactions` | Lists recurring rules |
| `POST` | `/api/v1/finance/recurring-transactions` | Creates a weekly, monthly or yearly recurrence |
| `PUT` | `/api/v1/finance/recurring-transactions/{id}` | Updates, pauses or resumes a recurrence |
| `DELETE` | `/api/v1/finance/recurring-transactions/{id}` | Deletes the rule while retaining generated occurrences |
| `GET` | `/api/v1/finance/budgets?month=yyyy-MM` | Returns budgets and spending per category |
| `PUT` | `/api/v1/finance/budgets/{category}?month=yyyy-MM` | Sets the category's monthly limit |
| `DELETE` | `/api/v1/finance/budgets/{category}?month=yyyy-MM` | Removes the category limit |
| `GET` | `/api/v1/finance/categories` | Lists expense categories |
| `POST` | `/api/v1/finance/categories` | Creates a custom category |
| `PUT` | `/api/v1/finance/categories/{id}` | Renames a custom category |
| `DELETE` | `/api/v1/finance/categories/{id}` | Deletes an unreferenced custom category |
| `GET` | `/api/v1/finance/summary?month=yyyy-MM` | Calculates the monthly summary |
| `GET` | `/api/v1/finance/trends?month=yyyy-MM&months=6` | Returns income, expenses and balance trends over 2 to 12 months |
| `GET` | `/api/v1/finance/reports/overview?from=yyyy-MM&to=yyyy-MM` | Returns historical financial analysis for a monthly period (defaults to 6 months ending at current UTC month) |
| `GET` | `/api/v1/finance/goals` | Lists the user's financial goals |
| `POST` | `/api/v1/finance/goals` | Creates a financial goal |
| `GET` | `/api/v1/finance/goals/{id}` | Gets a financial goal |
| `PUT` | `/api/v1/finance/goals/{id}` | Updates name, target and deadline |
| `DELETE` | `/api/v1/finance/goals/{id}` | Deletes a financial goal |
| `GET` | `/api/v1/finance/goals/{goalId}/contributions` | Lists a goal's contribution history |
| `POST` | `/api/v1/finance/goals/{goalId}/contributions` | Records a manual or income-linked contribution and recalculates progress |
| `DELETE` | `/api/v1/finance/goals/{goalId}/contributions/{contributionId}` | Removes a contribution and recalculates progress |
| `GET` | `/api/v1/finance/projections/cash-flow?months=6` | Projects 1 to 12 months using recorded transactions and future recurrences |
| `GET` | `/openapi/v1.json` | OpenAPI document |
| `GET` | `/swagger` | Swagger UI |

The internal `DELETE /api/v1/internal/account-data` endpoint deletes private income, expenses, recurrences, budgets and goals for the user identified by the internal header.

`POST /api/v1/finance/transactions/{id}/conversion` runs inside a single database transaction: it creates the target record with a new ID and removes the source transaction. `category` is required when `targetType` is `EXPENSE` and must be `null` when `targetType` is `INCOME`. Recurrence occurrence metadata is preserved without changing the recurring rule, and goal contribution snapshots remain in the ledger while the database clears `sourceIncomeId`. `GET /api/v1/finance/reports/overview` accepts optional `from` and `to` parameters in `yyyy-MM` format, defaulting to a 6-month window ending at the current UTC month.

The `month` parameter is optional. When omitted, summary, trends and budgets use the current UTC month. Trends end at the reference month and accept 2 to 12 consecutive months.

Lists accept inclusive `from` and `to` filters in `yyyy-MM-dd` format; expenses also accept `category`. Recurring rules materialize due occurrences idempotently on creation, when querying user data, and daily at `00:05`.

A goal's current amount is controlled by the contribution ledger. Creation accepts an initial balance; subsequent progress changes use `contributions` endpoints, preserving each movement's date and note. A contribution may specify `sourceIncomeId`; the service verifies that the income belongs to the same user and stores a snapshot of its description, amount and date for traceability even if the income is later changed or deleted.

Income returns `goalAllocatedAmount` and `goalAvailableAmount`. Linked contributions must never exceed the income amount, including concurrent requests, and income cannot be reduced below the amount reserved for goals. Deleting a contribution releases its amount again.

Each user has six default categories and may create custom ones. Stable codes preserve reports after renaming; default categories are protected and custom categories can be deleted only when no expenses, budgets or recurrences reference them.

Finance Service neither issues nor validates JWT. Authentication belongs exclusively to the BFF, and this service stays on an internal network in Docker Compose.
The lifecycle endpoint is idempotent and receives `X-Finance-Control-User-Id` only over the internal network.

## Observability

Each request receives a UUID in `X-Correlation-ID`. The service preserves a valid
value propagated by the BFF or generates a new one, returns it in the response
and includes it in ProblemDetails responses. Console logs use Logstash JSON and
record correlation ID, method, path, HTTP status and duration without logging
payloads or financial identifiers.

## Persistence

Flyway exclusively controls the schema. Hibernate uses `ddl-auto: validate` and does not automatically create or modify tables. In production, the service uses its dedicated local PostgreSQL `17` database on ZimaOS (Neon preserved only as a reserve, zero cost).

Current migrations:

- `V1__create_finance_tables.sql`: `incomes` and `expenses` tables, constraints and indexes.
- `V2__scope_finance_data_by_user.sql`: scopes income and expenses by owner.
- `V3__add_budgets_and_recurring_transactions.sql`: recurring rules, occurrences and monthly budgets.
- `V4__add_financial_goals.sql`: goals scoped by user, constraints and deadline index.
- `V5__add_financial_goal_contributions.sql`: contribution ledger with initial balance backfill, user isolation and safe progress updates.
- `V6__link_goal_contributions_to_incomes.sql`: optional income link and auditable contribution source snapshot.
- `V7__add_custom_finance_categories.sql`: per-user category catalog, default code backfill and referential integrity for expenses, budgets and recurrences.

Connection variables:

| Variable | Local default |
|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/finance_control_finance` |
| `SPRING_DATASOURCE_USERNAME` | `finance_app` |
| `SPRING_DATASOURCE_PASSWORD` | `local_finance_password` |

## Local execution

Requires JDK `21`, Maven `3.9.12` and an available PostgreSQL database with configured credentials.

```powershell
mvn --batch-mode --no-transfer-progress clean verify
mvn spring-boot:run
```

The application listens at `http://localhost:8081`. Override the port with `SERVER_PORT`.

See the examples in [finance-control-finance-service.http](finance-control-finance-service.http),
the [versioned OpenAPI contract](openapi/openapi-v1.json) and
[controllers](src/main/java/com/financecontrol/finance/api) for payloads and responses.
Connection and port defaults are in [application.yml](src/main/resources/application.yml).

## Docker Compose

For the integrated environment, follow the [finance-control-infra README](https://github.com/Matheus22003/finance-control-infra#readme),
including that repository's prerequisites, variables and Compose command.

Finance Service does not publish a host port in that environment. Application calls go through the BFF.

## Tests

The [test profile](src/test/resources/application-test.yml) uses H2 `2.4.240` in
PostgreSQL compatibility mode and runs the Flyway migrations from
`src/main/resources/db/migration`, with Hibernate validation. Automated H2 tests
do not establish execution against real PostgreSQL `17` (used in production on
ZimaOS, with Neon preserved only as a reserve), its lock/concurrency semantics,
backup/restore or integrated delivery through the BFF. The image build also runs
`mvn clean verify`.

```powershell
mvn --batch-mode --no-transfer-progress clean verify
docker build --tag finance-control-finance-service:local .
```

## Continuous integration

The [ci.yml](.github/workflows/ci.yml) workflow runs on pushes and pull requests
to `main` and `develop`, and manually. It uses the Dockerfile, which pins Maven
`3.9.12` and Java `21`, to compile the service, run tests and validate the final
image. It also validates the OpenAPI snapshot with oasdiff and, for PRs whose
base has a contract, blocks breaking changes classified as errors.

The [publish-image.yml](.github/workflows/publish-image.yml) workflow publishes
`ghcr.io/matheus22003/finance-control-finance-service` for `linux/amd64` and
`linux/arm64`, with SBOM and provenance, on pushes to `main`/`develop`, `v*` tags
or manual runs. `main` and `develop` receive the branch tag and
`sha-<first 12 characters>`; `v*` tags lose the `v` prefix; manual runs on another
branch use `manual-<12 characters>`.
CI and publication are separate workflows; publication does not wait for the CI
workflow result. There is no path filter: merging only README changes into `main`
can also publish an image. A consumer with automatic updates may deploy it;
publication, deployment and database migration are distinct operations.

The current [Dockerfile](Dockerfile) healthcheck probes `/health`. This global
health endpoint may query the datasource; liveness/readiness do not establish
database integrity. Use the [versioned migrations](src/main/resources/db/migration)
and a separate PostgreSQL rehearsal for migration decisions.

## Direct versions

Dependencies:

- `org.springframework.boot:spring-boot-starter-web:4.0.3`
- `org.springframework.boot:spring-boot-starter-actuator:4.0.3`
- `org.springframework.boot:spring-boot-starter-validation:4.0.3`
- `org.springframework.boot:spring-boot-starter-data-jpa:4.0.3`
- `org.springframework.boot:spring-boot-starter-flyway:4.0.3`
- `org.flywaydb:flyway-database-postgresql:11.14.1`
- `org.postgresql:postgresql:42.7.10`
- `org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.3`
- `org.springframework.boot:spring-boot-starter-test:4.0.3`
- `com.h2database:h2:2.4.240`

Maven plugins:

- `org.apache.maven.plugins:maven-compiler-plugin:3.14.1`
- `org.apache.maven.plugins:maven-surefire-plugin:3.5.4`
- `org.springframework.boot:spring-boot-maven-plugin:4.0.3`

Docker images:

- Build: `maven:3.9.12-eclipse-temurin-21-alpine`
- Runtime: `eclipse-temurin:21.0.11_10-jre-alpine-3.23`

Images are also pinned by digest in the Dockerfile.

## Contributing and documentation

Verify these versions in [pom.xml](pom.xml) and the [Dockerfile](Dockerfile).
Run the checks before opening PRs. API changes must keep the OpenAPI contract
and BFF compatible. Keep `README.md` (English) and `README.pt-BR.md` synchronized,
including commands, links and diagrams; both languages should be reviewed before merging.
