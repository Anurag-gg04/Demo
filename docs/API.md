# REST API contract

Base path is `/api`. JSON uses UTF-8. Administrative list/detail records use database-style snake_case fields; configuration and dashboard DTOs use camelCase. Timestamps are ISO-8601 UTC. Monetary values are JSON decimal numbers with server calculations in BigDecimal. Error bodies contain `{ "message": "safe explanation" }`.

Authentication is a Redis-backed `SESSION` cookie. Send the same cookie on all requests. Fetch `GET /api/auth/csrf`; use its `headerName` and `token` on every POST, PATCH, PUT or DELETE, including login and logout. Refresh the token after login/MFA rotates the session.

## Authentication

| Method | Path | Body / result |
|---|---|---|
| GET | /auth/csrf | `{headerName, token}` |
| POST | /auth/login | `{email,password}` → `{mfaRequired}` |
| POST | /auth/mfa/verify | `{code:"123456"}` → `{authenticated:true}` |
| POST | /auth/logout | CSRF required; 204 |
| GET | /auth/me | ADMIN identity, role, MFA state, idle timeout |
| GET | /auth/sessions | Owned active session handles, creation/access time and current flag |
| DELETE | /auth/sessions/{handle} | Revoke an owned opaque session handle; 204 |

Password verification alone grants no privileges when MFA is enabled. Challenges last three minutes. A TOTP timestep cannot be accepted twice. Password failures lock an account after five failures for 15 minutes. Redis also applies account/IP/MFA attempt budgets.

## Beneficiaries

| Method | Path | Meaning |
|---|---|---|
| GET | /admin/users | Paged synthetic beneficiaries with account and balance |
| POST | /admin/users | Create beneficiary and opening ledger entry; 201 |
| GET | /admin/users/{id} | Profile, account balance, recent credits/transactions |
| PATCH | /admin/users/{id} | Update permitted profile fields or archive |

Create body:

```json
{"name":"Demo Account 021","email":"account21@virtualbank.test","mobile":"DEMO-000021","institution":"VirtualBank Sandbox","openingBalance":"5000.00"}
```

PATCH requires `name,email,mobile,institution,status`, where status is ACTIVE or ARCHIVED. Opening balance cannot be edited. Archiving is rejected while any credit is not EXPIRED. Email must end in `.test`; mobile must match `DEMO-[0-9]{4,12}`. There is no real bank-account or external recipient field.

## Temporary credits

POST `/admin/accounts/{account_id}/temporary-credits` requires an `Idempotency-Key` of 16–80 letters, digits or hyphens. Use a new UUID for each new intent; reuse it unchanged for retries.

```json
{"amount":"50000.00","description":"Product demonstration credit","internalReference":"DEMO-001","notes":"Reviewer session"}
```

Amount: 0.01–10,000,000.00, maximum two decimal places. Description: 1–240 characters. Internal reference: 1–80. Notes: up to 1,000. Expiry duration is server configuration, never client input.

Response 201 includes `id,reference,account_id,beneficiary,amount,created_at,expires_at,status,balance_after_creation,current_balance,notifications`. An exact idempotent retry returns the same credit/reference and original creation balance, plus the current balance/lifecycle. A key reused with a different canonical request returns 409.

GET `/admin/temporary-credits` lists credits. GET `/admin/temporary-credits/{id}` returns the credit, notifications, related ledger and audit events. States: ACTIVE, EXPIRED, EXPIRATION_FAILED. There is no public manual balance adjustment or delete endpoint.

## Records and monitoring

| Method | Path | Meaning |
|---|---|---|
| GET | /admin/dashboard | Live KPIs, activity series, distribution and recent records |
| GET | /admin/ledger | Append-only ledger records |
| GET | /admin/transactions | Searchable ledger transaction view |
| GET | /admin/transactions/{id} | Complete transaction record |
| GET | /admin/transactions/export | Sandbox-labelled CSV |
| GET | /admin/notifications | Local outbox |
| GET | /admin/notifications/{id} | Preview and processing attempts |
| GET | /admin/audit-logs | Protected administrative/worker audit |
| GET | /admin/audit-logs/{id} | Audit details |
| GET | /admin/audit-logs/export | Sandbox-labelled CSV |
| GET | /admin/payment-integration/status | Disabled payment boundary |
| GET | /admin/system-health | Database, Redis, worker and reconciliation |
| GET | /admin/settings | Read runtime settings and workspace name |
| PUT | /admin/settings | `{workspaceName}` updates the display name and audits the change |
| GET | /actuator/health | Minimal readiness status; no internal details |

## List contract

All list responses: `{items:[],total:0,page:0,size:12}`. Query parameters:

- `q`: search, maximum 120 characters.
- `page`: zero-based, maximum 1,000,000; `size`: 1–100, default 12.
- `sort`: newest, oldest, amount, name. Unsupported combinations use stable ID ordering.
- `status`: lifecycle/outbox/beneficiary status; ledger/transactions use entry type; audit uses outcome.
- `from`, `to`: YYYY-MM-DD, inclusive calendar boundaries in Asia/Kolkata.
- `min`, `max`: decimal amounts for credits and transactions.
- `accountId`: credits/ledger/transactions for an internal account.
- `creditId`: notifications and related ledger entries.
- `channel`: EMAIL or SMS for notifications.

CSV exports apply filters, include up to 10,000 records and reject larger sets with 400. Spreadsheet formula prefixes are neutralized. All records are administrator-only, including exports.

HTTP outcomes: 200 read/update/login, 201 creation, 204 logout/revoke, 400 invalid input, 401 unauthenticated/invalid challenge, 403 authorization/CSRF/sandbox-disabled, 404 missing record, 409 lifecycle/idempotency conflict, 429 rate limit, 500 sanitized unexpected error.
