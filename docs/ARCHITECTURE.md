# Architecture

VirtualBank is a modular monolith. MVC controllers handle validation and authorization. Transactional services own financial changes. JPA persists credit lifecycle entities; JdbcTemplate performs parameterized ledger/report queries and explicit row locks using the same Spring-managed datasource and transaction manager. Flyway owns schema changes; Hibernate validates the mapped entity.

```mermaid
flowchart LR
  A[Administrator browser] --> B[Nginx :8082]
  B --> C[Spring Security and MVC]
  C --> D[Credit and beneficiary services]
  C --> E[Reporting and session controls]
  D --> F[(MySQL ledger / outbox / audit)]
  E --> F
  C --> G[(Redis sessions / rate limits)]
  H[Scheduled workers] --> D
  H --> F
  H --> I[Local email and SMS simulation]
  C --> J[Disabled payment gateway]
```

## Data relationships

```mermaid
erDiagram
  admin_users ||--|| admin_mfa_configuration : configures
  admin_users ||--o{ temporary_credits : creates
  admin_users ||--o{ idempotency_keys : owns
  beneficiaries ||--|| sandbox_accounts : owns
  sandbox_accounts ||--|| account_balances : projects
  sandbox_accounts ||--o{ temporary_credits : receives
  sandbox_accounts ||--o{ ledger_entries : records
  temporary_credits ||--o{ ledger_entries : posts
  temporary_credits ||--o{ notification_outbox : generates
  temporary_credits ||--|| idempotency_keys : deduplicates
  notification_outbox ||--o{ notification_attempts : attempts
```

`audit_logs` uses stable internal actor/entity references for business and security events. `system_settings` stores the editable workspace name. MFA seeds remain in private operator configuration; the database stores only enabled state, a configuration fingerprint and the last accepted TOTP step.

## Credit transaction

1. Enforce ADMIN access, CSRF, explicit sandbox enablement and validated decimal input.
2. Lock the administrator row to serialize idempotency across accounts for that administrator.
3. Hash the administrator-scoped idempotency key and a canonical request. An exact retry returns the same credit; changed details produce 409.
4. Lock the synthetic active beneficiary/account and balance projection.
5. Insert the credit, positive ledger entry, balance update, idempotency record, two notification outbox rows and audit event in one transaction.
6. Return actual persisted records, creation balance and current balance.

The per-administrator lock intentionally favors straightforward correctness over high write throughput in a private demonstration workspace. Monetary calculations use BigDecimal and DECIMAL(19,2), never binary floating-point. Browser formatting is informational; the backend determines amounts and expiry.

## Expiration

Every tick selects up to 100 due credits with persisted deadlines. Each expiration takes a credit row lock, rechecks lifecycle/time/retry eligibility, locks its account balance, and posts a unique CREDIT_EXPIRY entry. The original TEMPORARY_CREDIT remains unchanged. A unique `(credit_id, entry_type)` constraint and a unique expiry idempotency reference prevent duplicate deductions. Independent credits on the same account serialize on its balance row.

Failures roll back the entire financial transaction. A separate transaction marks EXPIRATION_FAILED, records a sanitized event and schedules another attempt. Five failures stop automatic retries for that credit. Dashboard active counts exclude already-due credits even if processing is delayed. System Health exposes failures and reconciliation errors.

Restart recovery requires no browser or in-memory queue: due timestamps and statuses remain in MySQL. Injectable Clock supports deterministic time tests. The worker always records actual expiry processing time separately from the intended expiry timestamp.

## Notifications

One outbox row per `(credit, channel, event)` prevents duplicates. Workers claim rows with `FOR UPDATE SKIP LOCKED`, set PROCESSING, invoke local-only providers and commit SIMULATED or FAILED alongside an attempt and audit record. Processing occurs inside a short database transaction because providers only validate destinations; there is no network call. A crash rolls back the claim so the row remains retryable.

Emails require `.test`; SMS destinations require `DEMO-` references. The authenticated outbox is the local notification inbox. Mailpit is not needed. Status SIMULATED deliberately does not mean delivered.

## Integrity boundary

Database triggers reject ledger/audit UPDATE and DELETE operations. Foreign keys and check constraints protect relationships and balance arithmetic. The health endpoint reconciles the balance projection against SUM(ledger.amount). A database administrator can change schema/trigger definitions; this is not independent immutable storage or an externally anchored audit chain.
