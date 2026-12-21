# Security and operator recovery

This is a private synthetic financial sandbox, not a production banking service. No component can execute a live bank transfer or send external email/SMS. There is no public registration or customer role flow.

## Implemented controls

- ADMIN-only server authorization; password authentication uses BCrypt cost 12.
- Redis sessions, session rotation after password/MFA success, 20-minute inactivity expiry, HttpOnly and SameSite=Strict cookies; optional Secure cookies for HTTPS.
- Session listing exposes a hashed management handle rather than a bearer session identifier. Only sessions owned by the signed-in administrator may be revoked.
- Optional TOTP (HMAC-SHA1, 30-second steps, ±1 window), three-minute pending challenge, replay prevention and MFA attempt limits.
- Database lockout after five failed password attempts, plus Redis account/IP limits. No plaintext password, MFA seed or session cookie is written into audit records.
- CSRF protection on all mutations including authentication. Same-origin frontend, restrictive CSP, X-Frame-Options, encoded UI content and parameterized database queries.
- Input length/amount validation and a 32 KB proxy request limit. CSV exports neutralize formula prefixes.
- Atomic financial posting, row locks, unique idempotency references, append-only ledger/audit triggers and balance reconciliation.
- Secrets supplied through a private .env; no default administrator password. External modes fail closed.
- Non-root app container, loopback-only ingress, private MySQL/Redis network, local-only notification providers.

## Provision MFA

Generate at least 20 cryptographically random bytes and encode in base32. Store the resulting `ADMIN_MFA_SECRET` in the operator's private `.env` or secret manager, and provision it into the administrator's authenticator over a secure channel. Use SHA1 / 6 digits / 30 seconds. Do not put this secret in a ticket, log, screenshot, repository or browser JavaScript.

Recreate the app container. A change in the seed fingerprint or enabled state resets replay state and revokes existing administrator sessions. The database stores the fingerprint and last accepted timestep, never the seed. TOTP codes are never logged. There is no public enrollment endpoint or reusable online recovery code.

## Offline operator recovery

Recovery requires control of the private deployment files and Docker host. It is deliberately not available through a public endpoint.

1. Stop access: `docker compose stop nginx app`.
2. Edit `.env`: choose a new unique ADMIN_PASSWORD (16–72 UTF-8 bytes), and set `ADMIN_RECOVERY_ON_START=true`. Keep ADMIN_EMAIL equal to the provisioned administrator. If the authenticator is lost, securely provision a replacement ADMIN_MFA_SECRET.
3. Run `docker compose up -d --force-recreate app`. Verify app health and the ADMIN_RECOVERY audit event. Startup rotates the BCrypt hash, clears database lockout, and revokes the administrator's sessions. Redis rate limits naturally expire within 15 minutes.
4. Set `ADMIN_RECOVERY_ON_START=false` immediately, then run `docker compose up -d --force-recreate app nginx`.
5. Sign in with the new password and MFA. Keep the recovery audit evidence.

Do not leave recovery enabled; it deliberately repeats credential rotation on each startup while enabled. Changing a password variable without this explicit flag does not overwrite the provisioned password.

## Remaining assurance boundaries

Database triggers protect application-level history but cannot resist a privileged DBA dropping triggers or rewriting storage. Use separately administered immutable audit storage for stronger assurance. This demo uses one database identity for migration and runtime, with the local MySQL trigger-creation setting enabled. Separate least-privilege identities are recommended for a managed/shared environment.

Environment secrets are readable by an authorized Docker-host operator. TLS certificates, managed secret storage, external identity providers, maker-checker approvals, independent penetration testing and disaster recovery certification are not included. Vulnerability scan and test outcomes are recorded in TEST_REPORT.md; do not infer absence of vulnerabilities from unexecuted checks.

The current provisioning workflow supports one administrator. Password resets and MFA changes are operator-controlled, not self-service. The UI does not expose real financial account information or real recipient delivery configuration.
