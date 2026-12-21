# Configuration and troubleshooting

| Variable | Meaning | Default |
|---|---|---|
| ADMIN_EMAIL | Pre-provisioned administrator identifier | Required |
| ADMIN_PASSWORD | First-start password, or recovery password when explicitly enabled | Required, 16–72 UTF-8 bytes |
| ADMIN_MFA_SECRET | Private base32 TOTP seed, minimum 160 bits | Empty: MFA off |
| ADMIN_RECOVERY_ON_START | Explicit operator credential rotation and session revocation | false |
| DB_PASSWORD / MYSQL_ROOT_PASSWORD | Separate private application/root database credentials | Required |
| REDIS_PASSWORD | Private Redis credential | Required |
| SANDBOX_MODE_ENABLED | Allow internal temporary-credit creation | false in application; true in example |
| SEED_DEMO_DATA | Create 20 synthetic beneficiaries only when none exist | false in application; true in example |
| PRESENTATION_MODE | Same expiry workflow with a 60-second validity | false |
| COOKIE_SECURE | Require HTTPS for session cookies | false for loopback HTTP |
| WORKER_DELAY_MS | Worker delay after each tick | 2000 |
| PAYMENT_MODE | Only DISABLED is accepted | DISABLED |
| NOTIFICATION_MODE | Only SIMULATED is accepted | SIMULATED |

UTC timestamps are persisted. UI timestamps and date filters use Asia/Kolkata. Daily charts explicitly label UTC aggregation. Monetary input is limited to INR 0.01–10,000,000.00 per temporary credit.

The Compose file forces payment and notification modes to their safe supported values. It passes no provider credentials. The sandbox cannot be turned into a payment executor by changing an environment flag.

## Common issues

- **Login fails after editing .env:** Existing BCrypt hashes are not overwritten on ordinary startup. Use the explicit operator recovery workflow.
- **Account locked:** Wait 15 minutes. Do not repeatedly submit credentials. Both a Redis limit and database lockout apply.
- **401 after a timeout:** Sign in again. Sessions expire after 20 minutes of inactivity; logout deletes the server-side session.
- **403 on a write:** Refresh to obtain a fresh CSRF token. Clients must fetch `/api/auth/csrf` and send the returned header/token with the same cookies.
- **Docker unavailable:** Start Docker Desktop in Linux-container mode and confirm `docker info` works.
- **Port 8082 occupied:** Stop the conflicting service or change only the loopback publish port in Compose. The proxy preserves the host port in redirects.
- **Database credentials changed:** Existing MySQL volumes retain their original account passwords. Rotate credentials in MySQL as well; changing environment variables alone does not update them.
- **Ledger triggers fail during migration:** This local MySQL configuration enables `log_bin_trust_function_creators=1` to let the migration owner create protection triggers. A managed/shared database should instead use a DBA-approved migration identity and separate runtime grants.
- **Credit is due but not expired:** Check System Health, worker timestamps and EXPIRATION_FAILED records. Retries are bounded to five, at least 30 seconds apart. Do not modify ledger entries. Resolve the failure and use an operator-reviewed retry by resetting only the failed credit's attempt counter, retaining its audit evidence.
- **Notification failed:** The local worker retries at least 10 seconds apart, up to three attempts. No external delivery is attempted. Inspect the attempt history in the notification drawer.
- **No data on charts:** Values come from the database. Add a credit or run the optional scenario script; no visual metrics are fabricated.

## HTTPS deployment

Local Compose binds only 127.0.0.1. For a shared environment, terminate TLS at a controlled reverse proxy, set COOKIE_SECURE=true, keep MySQL/Redis private, install a trusted certificate, and restrict ingress to authorized administrators. Keep the forwarded host/protocol under proxy control. Obtain an independent security review before shared use. This package does not provision certificates, external identity services or managed secret storage.
