# Company presentation guide

Start the isolated local stack with `SANDBOX_MODE_ENABLED=true`, `SEED_DEMO_DATA=true`, and `PRESENTATION_MODE=true`. All four containers should be healthy. Open `http://localhost:8082` and sign in. If MFA is configured, complete the authenticator challenge.

1. Show the persistent SANDBOX indicator and PRESENTATION MODE / 60 seconds label.
2. Open Overview. Explain that every metric is calculated from the database.
3. Open Beneficiaries and search `Demo Account 001`. Inspect its internal SBX account, synthetic contact references and INR 5,000 opening balance. If prior active demo credits exist, wait for expiry before continuing.
4. Choose Create credit in its details drawer. Enter INR 50,000, a meaningful description, an internal reference and optional notes. Check the synthetic-credit confirmation.
5. Review the confirmation dialog, then create the credit. Show the actual reference, INR 55,000 balance after creation, creation time and expiry timestamp.
6. Open Credit Lifecycle. Search the reference and show the server-derived countdown. The screen refreshes every five seconds when not editing a filter or viewing a dialog.
7. Open Email & SMS, search the reference and preview both channels. Emphasize that SIMULATED means a local record, not external delivery.
8. Wait for expiry, approximately 60 seconds plus one scheduler tick. The browser can be closed; expiration still runs on the backend.
9. Reopen the beneficiary. Its balance is INR 5,000. Open Transactions: OPENING_BALANCE, TEMPORARY_CREDIT and CREDIT_EXPIRY remain available.
10. Open credit details to inspect creation and expiry audit events, original/expiry notifications and processing timestamps.
11. Show CSV export or print a transaction. Both identify the content as sandbox records.
12. Open Audit Logs, System Health and Integration Status. Confirm reconciliation errors are zero and external execution is disabled.
13. Open Security to show the protected administrator identity, session timeout, MFA state and session revocation.
14. Sign out and show that administrative data requires authentication again.

For ordinary 24-hour operation, set PRESENTATION_MODE=false and recreate the app container. Never edit expiry timestamps to accelerate a demonstration; use the presentation configuration.
