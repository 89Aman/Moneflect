# Privacy Policy for Moneflect

**Effective Date:** December 11, 2026  
**Contact Email:** shasarita23@gmail.com  
**Repository / Home Page:** https://github.com/89Aman/Moneflect

Moneflect is a personal finance and expense tracking Android application designed with a local-first privacy architecture.

## 1. Data We Access & How It Is Used
- **SMS Messages (`READ_SMS`) & Notification Access:** Used strictly on-device to detect bank transaction alerts, account balances, and credit card bill alerts. Raw SMS and notification bodies are never uploaded to external servers or persisted in plain text. OTPs, PINs, and authentication codes are discarded immediately.
- **Google Account & Gmail (`gmail.readonly`):** When you choose to connect Google Sign-In, Moneflect uses your OAuth access token solely to fetch bank, payment, and statement email alerts directly to your device for local parsing, and to authenticate encrypted cloud backups in your private Firebase storage path. Moneflect does not sell, share, or use Gmail data for advertising or third-party AI training.
- **Online Brand Lookup (Optional):** When enabled, Moneflect sends only the sanitized merchant or brand name (with UPI IDs, card numbers, and amounts stripped) to DuckDuckGo or Wikipedia APIs to suggest a spending category.
- **Encrypted Cloud Backups:** Backups are encrypted on your device before upload to Firebase Cloud Storage under your authenticated user ID.

## 2. Diagnostics & Security
- **Firebase Crashlytics, Play Integrity App Check & Sentry:** Used to detect crashes, verify app integrity, and improve stability. Financial ledger entries and raw SMS/email bodies are excluded from crash reports.

## 3. Data Retention & Deletion
- All ledger data is stored locally on your device in an encrypted SQLCipher database.
- You can delete your local database or delete all cloud backups at any time from **Settings** inside the app.
- For privacy questions or deletion requests, contact **shasarita23@gmail.com**.
