# Part 2 — Automated Data Ingestion, Reconciliation & On-Device AI

**Covers:** Plan Sections `04`, `05`, `08`, Settings in `12`, and Roadmap Phases `3`, `4`, and `5`.  
**Prerequisites:** See [00-prerequisites.md](./00-prerequisites.md#before-part-2-ingestion-reconciliation--local-ai).

Add automated transaction capture, deterministic parsing, deduplication, and on-demand local AI fallback on top of the verified Part 1 ledger.

---

## 1. Guided Onboarding & Permission Controls

- **Onboarding Steps (Part 2 Scope):** Welcome/privacy overview, Gmail OAuth consent, bank-app notification selection, `POST_NOTIFICATIONS` request, and initial date-ranged import with review summary.
- **Permission Rule:** Explain every permission before requesting it. Request it only when the user enables that feature. Declining any optional permission must never block the rest of the app.
- **No Broad SMS Dependency:** Do not require `READ_SMS` or `RECEIVE_SMS`. Rely on banking notifications, Gmail, and user-selected file imports.

---

## 2. Source Connectors & Local Filtering

- **Gmail Connector (`gmail.readonly`):**
  - Run in Google Cloud **Testing** mode with your own Gmail address as a test user (free, no CASA audit needed for personal use).
  - Fetch within a user-selected date range, filter financial senders/subjects locally, and discard unrelated emails without storing them.
- **Banking-App Notifications (`NotificationListenerService`):**
  - Filter strictly by user-selected banking/payment package names.
  - Discard all unrelated notifications immediately; never store OTPs, PINs, or auth codes.
- **Statement & Report Import (Storage Access Framework):**
  - Let users pick PDF/CSV bank statements and CIBIL PDF reports explicitly. Never request broad storage access.
- **Settings Controls:** Connect/disconnect each source, select allowed banking apps, view permission status and last sync time, and trigger manual Sync Now. Disabling a source stops future ingestion without deleting existing ledger records.

---

## 3. Deterministic Parsing & Reconciliation Pipeline

Follow this strict order for every incoming financial event:

1. **Local Filter:** Confirm the message is a relevant financial event.
2. **Deterministic Parser First (Optimization):** Write Kotlin/regex parsers for the 2–3 banks and credit cards you actually use first. Extract amount, currency, date, merchant, masked account suffix, reference/UTR, and direction. Expand parsers only when real messages fail.
3. **Reference-Based Deduplication:** Match overlapping email, notification, and statement records using bank transaction ID / UTR, source message ID, account identity, amount, currency, and timestamp. Store **one normalized transaction** linked to multiple `transaction_sources` rows.
4. **Transfer & Card Matching:** Detect own-account transfers and credit card repayments so they never double-count as income or expenses.
5. **Categorization & Merchant Rules:**
   - Apply saved `merchant_rules` first (user rules always outrank AI).
   - If the category is unknown or "Ask me after every expense" is enabled, send a privacy-safe local notification showing minimal summary details and quick category actions.
   - Offer "Remember this merchant's category" and store user corrections separately so future AI runs never overwrite them.

---

## 4. On-Device Local AI (Post-Install, Fallback Only)

- **Target Model & Runtime:** `Gemma 3 1B IT` (quantized INT4 `.litertlm` artifact) running on `LiteRT-LM`. Start at 2K–4K context tokens.
- **Post-Install Direct Download (Personal-First Optimization):**
  - Never bundle the model in the APK.
  - Deliver it via an explicit user-triggered direct download (or local sideload path) into app-private storage instead of Play for On-device AI packs.
  - Show exact artifact size before download, offer **Download AI model**, **Not now**, and a **Wi-Fi only** toggle.
  - Show progress, retry/cancel, and verify the downloaded file's **SHA-256 checksum** before activating it.
  - Keep the previous working model until any update finishes and verifies; switch atomically.
  - Provide **Delete downloaded AI model** in Settings without affecting ledger data or deterministic parsing.
- **Strict AI Boundaries:**
  - Invoke AI on a background dispatcher only when deterministic parsing or categorization is ambiguous, for FD notice extraction, or for read-only Q&A over local SQL summaries.
  - Never send raw financial messages to external LLM APIs.
  - Never expose OTPs, PINs, passwords, CVVs, or direct ledger write access to the model.
  - Validate every model output against strict schemas and deterministic financial checks.
  - Unload the model when idle and fall back cleanly to regex parsers + manual review on low memory or offline state.

---

## Exit Gate

- [ ] Declining Gmail, Notification Access, or `POST_NOTIFICATIONS` leaves the rest of the app usable.
- [ ] Same payment arriving via both Gmail and banking notification merges into 1 normalized transaction with 2 linked source rows.
- [ ] User category corrections and merchant rules persist and override AI predictions.
- [ ] AI model downloads only after user confirmation, passes SHA-256 verification, meets RAM/latency targets on a real phone, and deleting the model keeps all non-AI features working.
