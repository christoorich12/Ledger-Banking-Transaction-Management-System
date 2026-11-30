# Ledger.

A local banking simulation built with Java 21, Spring Boot, Spring JDBC, PostgreSQL, Flyway, Spring Security and Thymeleaf. Fictional customers, simulated CAD, and an append-only double-entry ledger.

## Features

- Customer search, contact editing, and paginated customer/account directories.
- Chequing and savings accounts with derived balances, freeze/activate controls and zero-balance closure.
- Atomic deposits, withdrawals and transfers with account locks and idempotent retries.
- Manager-only reversals that post correcting entries and preserve original history.
- Employee sessions, BCrypt passwords, CSRF, roles and access revocation for disabled employees.
- Statements with running balances and CSV export; daily volume, financial summaries, trial balance and audit history.
- Exact decimal money in API responses and browser displays, with reconciliation on the backend.

The interface follows the ivory, paper, stone and green design references. Instrument Serif and Geist load from Google Fonts when available, with system fallbacks. All dashboard statistics come from PostgreSQL.

## Architecture

```mermaid
flowchart LR
    UI[Thymeleaf / CSS / JS] --> Security[Session / CSRF / roles]
    Security --> Controller[Controllers / validation]
    Controller --> Service[Services / transactions]
    Service --> Repository[Spring JDBC / bound SQL]
    Repository --> DB[(PostgreSQL)]
    Migrate[Separate migration process] --> DB
```

```mermaid
erDiagram
    CUSTOMERS ||--o{ ACCOUNTS : owns
    GL_ACCOUNTS ||--o| ACCOUNTS : backs
    GL_ACCOUNTS ||--o{ LEDGER_ENTRIES : receives
    TRANSACTIONS ||--|{ LEDGER_ENTRIES : posts
    TRANSACTIONS o|--o| TRANSACTIONS : reverses
    USERS ||--o{ TRANSACTIONS : creates
    USERS ||--o{ AUDIT_LOGS : acts
```

The bank cash GL account is an asset. Each customer account has a unique liability GL account. Deposits debit cash and credit the liability; withdrawals do the reverse. Transfers debit the sender liability and credit the recipient liability. Customer balances are always credits minus debits, derived from ledger entries.

Posting locks the idempotency key, checks any original request, locks account rows in ascending ID order, checks status and funds, and writes the event, both entries and audit record in one transaction. Status changes use the same locks. Exceptions roll everything back. Deferred database triggers require two equal, balanced postings to the correct GL accounts. Triggers and runtime permissions prohibit rewriting financial history. Versioned Flyway migrations provide the schema, audit functions, indexes and reporting views; applied versions remain unchanged.

## Docker setup

Install Docker Desktop, then run in PowerShell:

```powershell
Copy-Item .env.example .env
# Replace all three password placeholders in .env with different strong values.
docker compose up --build
```

Open **http://localhost:8080**. Sign in with `LEDGER_ADMIN_USERNAME` (default `manager`) and your `LEDGER_ADMIN_PASSWORD`. The manager is created only when the employee table is empty. Changing the environment variable later does not reset an existing employee password. Employee passwords require at least 12 characters and at most 72 UTF-8 bytes.

| Variable | Purpose |
| --- | --- |
| `DB_NAME` | Database name; default `ledger_db` |
| `DB_USERNAME`, `DB_PASSWORD` | Restricted runtime login; default username `ledger_app` |
| `MIGRATION_USERNAME`, `MIGRATION_PASSWORD` | Separate owner/provisioning login; default username `ledger_owner` |
| `LEDGER_ADMIN_USERNAME`, `LEDGER_ADMIN_PASSWORD` | Initial employee manager |
| `LEDGER_DEMO=true` | Optional fictional seed data for an empty database |

Compose starts PostgreSQL, completes the one-shot migrator, then starts the web app. Only the migrator receives owner credentials. The web app has Flyway disabled and receives the restricted runtime login. That login can read application tables/views, insert required records, and update customer contact fields, account status and employee enabled state. It cannot create schema objects, truncate tables, delete history or rewrite postings. The local migration owner requires role-management privileges; Compose initializes it as the database administrator.

Ports bind to localhost. Data persists in `ledger_data`; `docker compose down` retains it. Do not remove that volume unless you intend to discard the database.

### Existing shared-role installations

The original setup made `ledger_app` the database owner. Environment changes do not alter an existing volume's roles. Back up the database and stop the app before upgrading. For the original local defaults:

```powershell
docker compose stop app
docker compose exec db psql -U ledger_app -d ledger_db
```

In psql:

```sql
CREATE ROLE ledger_owner LOGIN SUPERUSER;
\password ledger_owner
REASSIGN OWNED BY ledger_app TO ledger_owner;
ALTER DATABASE ledger_db OWNER TO ledger_owner;
\q
```

Set matching migration credentials in `.env`, retain/set the runtime password separately, then run `docker compose up --build`. The migrator applies pending versions and restricts `ledger_app`. For other installations, have the database administrator perform the equivalent ownership transfer. Do not delete existing data to bypass a role error.

## Existing PostgreSQL server

Install JDK 21 and create `ledger_db` owned by a migration administrator that can provision the runtime login. Then:

```powershell
$env:DB_URL = 'jdbc:postgresql://localhost:5432/ledger_db'
$env:MIGRATION_USERNAME = 'ledger_owner'
$env:MIGRATION_PASSWORD = 'your-migration-owner-password'
$env:DB_USERNAME = 'ledger_app'
$env:DB_PASSWORD = 'your-runtime-database-password'
$env:LEDGER_ADMIN_PASSWORD = 'your-initial-manager-password'
.\mvnw.cmd package -DskipTests
java '-Dloader.main=com.ledger.banking.DatabaseMigrations' -cp target/banking-system-1.0.0.jar org.springframework.boot.loader.launch.PropertiesLauncher
if ($LASTEXITCODE -ne 0) { throw 'Database migration failed' }
Remove-Item Env:MIGRATION_USERNAME,Env:MIGRATION_PASSWORD
.\mvnw.cmd spring-boot:run
```

The migration process applies Flyway versions and runtime grants. It rejects a runtime login that still owns objects or belongs to other roles. The app itself does not migrate. Maven does not read `.env`; Compose does. The wrapper downloads Maven 3.9.11 on first use. On macOS/Linux, make `mvnw` executable and use `./mvnw`.

## Disposable preview

Without Docker or an installed database:

```powershell
$env:LEDGER_ADMIN_PASSWORD = 'choose-a-temporary-preview-password'
.\mvnw.cmd test-compile exec:java '-Dexec.mainClass=com.ledger.banking.LocalPreview' '-Dexec.classpathScope=test'
```

Open http://localhost:8080 as `manager`; stop with Ctrl+C. Each launch creates a new temporary PostgreSQL database and fictional data. This test-only preview uses its temporary owner to migrate in-process; use separate migration/runtime credentials for persistent development. Binaries download on first use. Embedded PostgreSQL must run as a regular user on Linux.

### Screenshots and visual verification

Actual screenshots could not be captured because this environment's browser/native capture connection is unavailable. No mockup is presented as an application screenshot. The preview exposes the dashboard, directories, transactions, statements, reports and audit pages. Automated DOM checks exercise pagination, record pickers, exact report amounts and reversal submission; browser layout, keyboard interaction and responsive styling still require visual review.

## Verification

```powershell
.\mvnw.cmd verify
npm ci
npm test
```

Use Node 24 for the JavaScript tests. Maven verification runs the acceptance suite, packages the executable JAR, then tests the packaged migrator and a separate runtime-only web process over HTTP. Tests use disposable PostgreSQL and never connect to your configured development database.

For Docker/Testcontainers instead of embedded PostgreSQL:

```powershell
$env:LEDGER_TESTCONTAINERS = 'true'
.\mvnw.cmd verify
Remove-Item Env:LEDGER_TESTCONTAINERS
```

Local results on November 30, 2026: **51 PostgreSQL/Spring tests, 1 packaged-process integration test, and 9 JavaScript tests passed**. Java targets version 21; local execution used Java 23.0.2 and PostgreSQL 14.15. CI uses Java 21 and Testcontainers PostgreSQL 17. Docker is unavailable locally, so Compose and Linux CI execution are not claimed as tested here.

Coverage includes concurrent withdrawals, failed-credit rollback, duplicate/conflicting retries, exact cents above JavaScript's safe integer range, reconciliation, all three reversal types, concurrent corrections, authorization, CSRF, restricted database privileges and paginated search. Results go to `target/surefire-reports/` and `target/failsafe-reports/`.

CI keeps test/build failures blocking. Diagnostic uploads run only after a failure, retain reports for three days, and are non-blocking if artifact storage is full. This prevents upload quota issues from determining the verification result; it does not change the account's storage quota. Java sources use Google Java Format 1.25.2 AOSP style, with `.editorconfig` settings.

## API

After signing in, open **http://localhost:8080/swagger-ui/index.html**. OpenAPI JSON is at `/v3/api-docs`. Only `/api/health` is public.

| Operation | Endpoint |
| --- | --- |
| CSRF token | `GET /api/csrf` |
| Customer directory | `GET /api/customers?search=alex&page=0&size=25` |
| Customer create/details/edit | `POST /api/customers`, `GET/PUT /api/customers/{id}` |
| Account directory | `GET /api/accounts?search=morgan&status=ACTIVE&page=0&size=25` |
| Customer accounts | `GET /api/customers/{id}/accounts?page=0&size=25` |
| Account open/details | `POST /api/accounts`, `GET /api/accounts/{id}` |
| Status controls | `PATCH /api/accounts/{id}/freeze`, `/activate`, `/close` |
| Money movements | `POST /api/transactions/deposit`, `/withdraw`, `/transfer` |
| Correction | `POST /api/transactions/{id}/reverse` |
| Recent history/dashboard | `GET /api/transactions`, `GET /api/dashboard` |
| Statement | `GET /api/accounts/{id}/statement?from=2026-01-01&to=2026-12-31` |
| Reports | `GET /api/reports/summary?from=2026-01-01&to=2026-12-31` |
| Audit | `GET /api/audit-logs` |
| Employees | `GET/POST /api/employees`, `PATCH /api/employees/{id}` with `{"enabled":false}` |

Customer/account collections now return a page envelope instead of an unbounded array:

```json
{"items":[],"page":0,"size":25,"totalItems":0,"totalPages":0}
```

Pages are zero-based; sizes range from 1 to 100 and default to 25. Invalid bounds return HTTP 400. Search, counts, and selection-control pagination run on the server.

In Postman, GET `/login` and retain its cookie and hidden `_csrf` value. POST form-encoded `username`, `password` and `_csrf` to `/login`. Then GET `/api/csrf`; send the returned header name/token with every write request and retain the session cookie. The interface handles this automatically.

Deposit/withdrawal body:

```json
{"accountId":1,"amount":"500.00","description":"Cash deposit"}
```

Transfer body:

```json
{"fromAccountId":1,"toAccountId":2,"amount":"50.00","description":"Account transfer"}
```

Reversal body (manager only):

```json
{"reason":"Duplicate cash receipt"}
```

Send `Idempotency-Key: <a-new-UUID>` plus the CSRF header for financial operations. Keep the same key for an identical retry. Different details with the same key return HTTP 409. Amounts must be positive CAD with at most 17 integer digits and two fractional digits. Requests accept decimal strings; all monetary responses are strings to retain every cent in browsers.

Reversals copy the original amount and invert its postings. Clients cannot choose a replacement amount. A unique `reversal_of` reference permits one correction per original. Reversals cannot themselves be reversed. Both accounts must be active, and the debited account must have sufficient funds. Statements retain both events and show the correction reason on the new entry.

Reports return `reconciliation.total_debits`, `total_credits`, `difference`, `invalid_transactions` and `balanced`, computed with PostgreSQL NUMERIC and Java BigDecimal in a consistent snapshot. The browser displays the server's totals and verdict; it never reconciles financial amounts with floating-point arithmetic. BigInt retains exact cents; only a bounded chart geometry ratio becomes a Number. Activity summaries net reversal effects on the correction date. Daily volume lists corrections separately, and the dashboard labels gross deposits. Trial balance and highest-balance customers are all-time/current. Statement running balances include entries before the selected range. Dates use Eastern time and inclusive bounds.

| Permission | Teller | Manager | Auditor |
| --- | --- | --- | --- |
| View customers, accounts, history, statements | Yes | Yes | Yes |
| Edit customers, open accounts, deposit/withdraw/transfer | Yes | Yes | No |
| Reverse transactions, manage status and employees | No | Yes | No |
| Read financial reports and audit | No | Yes | Yes |

This is a local educational simulation without real banking connections, password recovery, MFA, login throttling, multi-currency support or production deployment hardening. Directories are paginated; transaction history is capped at 200 and audit history at 500. Statements and report details are currently unpaginated. Keep credentials and generated database/build files out of shared source files.
