# Scope, PDF comparison and limits

The supplied ten-page project overview was read before implementation. It describes a previous archive; that source archive was not provided in this workspace. This repository is a new implementation of the explicitly requested stack and workflows, not a patch to unseen legacy source.

| Area | Supplied PDF | Implemented requested behavior |
|---|---|---|
| Due-time event | ACTIVE → REPAYMENT_DUE, no debit | ACTIVE → EXPIRED, separate CREDIT_EXPIRY entry removes the temporary credit |
| Presentation mode | Shortened due-time status only | 60-second balance restoration through the same posting logic as 24-hour mode |
| Customer pages | Historical sources retained but blocked | No customer pages, registration or customer login |
| Financial integration tables | Legacy/planned provider groundwork | Focused sandbox schema; disabled PaymentGateway boundary; no unused provider workflows |
| Authentication | Session/BCrypt, no production MFA | Optional TOTP, replay prevention, Redis sessions, lockout, session revocation and operator recovery |
| Notifications | Limited simulated outbox | Separate email/SMS records for creation/expiry, previews, attempt history and bounded retry worker |
| Verification | Compilation/runtime tests not executed there | See actual results from this environment in TEST_REPORT.md |

## Explicit limits

- Intended for private sandbox review. It is not certified or declared production-ready for financial services.
- One pre-provisioned administrator; no administrator invitation UI or public recovery service. This keeps access consistent with the private administrative workspace requirement.
- Protected audit/ledger tables are not immutable against privileged database operators.
- CSV exports are capped at 10,000 matching records; detail drawers show up to 100 recent account records with access to the full paginated views.
- Credit writes serialize per administrator for straightforward idempotency correctness. The included load exercise is not a scale benchmark.
- Automatic expiry retries stop at five failures. Notifications stop at three. Failures remain visible and require operator diagnosis after the bound is reached.
- Optional seed data starts with 20 beneficiaries and opening balances. `scripts/seed-scenarios.mjs` creates active/expired examples through real APIs and real scheduler timing, instead of inserting manufactured lifecycle outcomes.
- The local notification inbox replaces the optional Mailpit service. No SMTP or SMS delivery integration exists.
- Reports contain UTC storage times and Asia/Kolkata display/filter times. Daily activity charts use labelled UTC date buckets.
- No live money movement, banking credentials, real customer onboarding, compliance certification, external notification identity, provider webhook, settlement or repayment processing is included.
