# Actual verification results — 6 December 2026

## Java and integration

`mvn clean verify` passed: 24 tests, zero failures, errors or skipped tests. Testcontainers used real MySQL 8.4 and Redis. Coverage includes monetary posting, exact restoration, overlapping/concurrent expiry, concurrent credits, request-bound idempotency, atomic rollback, bounded expiry/outbox retries, non-sandbox rejection, disabled sandbox, append-only tables, authentication, authorization, CSRF, lockout, rate limits, validation, parameterized search, TOTP challenge, session rotation and replay rejection.

The test datasource was corrected to explicitly use UTC, matching runtime configuration. The final run passed after that correction.

## Browser acceptance

22 checks passed using installed Chrome through Playwright: login, all navigation views, beneficiary creation/search, credit confirmation and INR 5,000 → 55,000 balance, live countdown, email/SMS previews, real 60-second server expiry, balance restoration, preserved opening/credit/expiry entries, four notification records, transaction detail, CSV export, pagination, desktop/tablet/mobile, dark theme and logout. No browser exceptions, CSP violations or server errors were observed in the run.

Eight additional checks passed: owned-session listing/revocation, revoked-session rejection, CSRF rejection, idle-timeout policy, settings persistence, stored-XSS encoding, beneficiary edit/archive with preserved history, CSP/cookie attributes.

## Restart recovery

Passed with the application stopped across a credit deadline and restarted: Redis session retained, due credit recovered, exact balance restored, one expiry entry, original history preserved, four notification records and zero reconciliation errors.

## Performance

k6 authenticated read smoke: three virtual users for 20 seconds. 566 requests, zero HTTP failures, 564 successful response checks, p95 62.84 ms, average 33.98 ms. All configured thresholds passed. This is a small local smoke test, not a capacity benchmark.

## Dependencies

Initial scan: 15 HIGH/CRITICAL package matches. Compatible Jackson, Netty and Tomcat updates reduced the final scan to two Spring MVC alerts. Their documented XSLT/SSE-fragment prerequisites are absent from this application; see docs/DEPENDENCY_REVIEW.md for vendor links and the enterprise-patch constraint. Raw reports are retained. No alerts were suppressed. A zero-alert scan is not claimed.

## Limits and evidence

No independent penetration test, infrastructure-image OS scan, prolonged soak test, TLS deployment test or financial-services certification was performed. Real external payments/notifications are disabled by design. Flyway emitted a MySQL 8.4 support-version warning despite successful migrations and integration tests.

Evidence is under verification/: JUnit XML, browser/security/restart JSON, performance summary, dependency scans and screenshots. Logs contain no operator .env secrets in the packaged evidence. The private .env is excluded from the ZIP.
