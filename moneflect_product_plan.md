**MONEFLECT**

**Product & Technical Plan**

Your money, in clear view.

A local-first Android finance tracker with transaction intelligence, credit health, fixed-deposit tracking and encrypted Firebase backup.

![Twelve Moneflect app-icon concepts](./moneflect_product_plan_assets/logo_concepts.png)

Twelve logo directions retained as selectable app-icon concepts.

**PRODUCT BASELINE • DECEMBER 2026**

Prepared as an implementation blueprint. Screens and data examples are illustrative; no application, integration or cloud resource is deployed by this document.

# Document map

**00** Brand recommendation: Moneflect

**01** Product vision and non-negotiable principles

**02** Visual identity and interaction design

**03** Navigation and screen specifications

**04** Onboarding, permissions and data sources

**05** Transaction processing and categorization

**06** Financial accounting rules

**07** Accounts, credit cards, CIBIL and fixed deposits

**08** Local AI architecture

**09** Local data model

**10** Security and privacy architecture

**11** Firebase architecture and encrypted backup

**12** Settings and user controls

**13** Development roadmap

**14** Acceptance tests, risks and release gates

> **Reading note**
>
> This plan separates confirmed product decisions from implementation items that must be validated on target Android devices and in the current Google/Firebase project configuration.

# 00 Brand recommendation

## Recommended working name: Moneflect

Moneflect is a coined blend of “money” and “reflect”. It positions the product as a clear, personal view of financial activity rather than only an expense logger. The name suits a product that brings accounts, transfers, spending, credit health, fixed deposits and financial insights into one place.

> **Tagline**
>
> Your money, in clear view.

## Why this name fits

- Distinctive enough to build a product identity around, while still hinting at money and reflection.

- Works for a broader financial ledger: spending, incoming money, accounts, cards, FDs and net worth.

- Pairs naturally with the selected calm visual identity and the twelve geometric icon concepts.

- Short enough for an Android launcher label and a compact wordmark.

## Brand usage

| **Brand element**  | **Working direction**                                                   |
|--------------------|-------------------------------------------------------------------------|
| Product name       | Moneflect                                                               |
| Tagline            | Your money, in clear view.                                              |
| Voice              | Calm, precise, private and helpful; avoid financial hype.               |
| Visual identity    | Forest green, sage and warm neutrals; geometric symbol; clean wordmark. |
| App launcher label | Moneflect                                                               |

> **Naming clearance**
>
> Moneflect is a proposed working name, not a confirmed trademark or domain clearance. Before public release, search relevant trademark classes, app stores, company names and domains in the target markets. Do not commit to paid branding or distribution until clearance is complete.

# 01 Product vision

Build a private, Android-first personal finance application that consolidates financial activity from permitted email, banking-app notifications and user-imported documents. It should maintain a reliable ledger across bank accounts, UPI, credit cards, cash and fixed deposits, while letting the user review and correct every classification.

## Product promise

> **One clear financial picture**
>
> The user can open the app, understand their money position quickly, find any transaction, see which account it belongs to, and correct an error without navigating through unnecessary screens.

## Core principles

- Local-first: financial parsing, categorization, calculations and the default ledger run on the phone.

- User-controlled: every data source, notification behaviour, theme, app icon and automation has a visible setting.

- Accurate accounting: transfers, card purchases, card repayments, refunds and FD movements are not double-counted.

- Explainable automation: show the source, confidence/review status and reason for classifications when useful.

- Recoverable: verified, encrypted backups can be downloaded and restored after device loss, app-data deletion or database corruption.

- Cost-aware: target zero monthly infrastructure spend, while acknowledging that Firebase Blaze can charge for usage beyond included allowances.

## Out of scope for the first release

- Direct bank login, credential collection or automated bank-account control.

- Trading, investment execution, lending or credit decisions.

- Cloud AI processing of raw personal emails, SMS or banking notifications.

- Guaranteed real-time bank balances or automatic live CIBIL retrieval without an authorized integration.

- Real-time multi-device database synchronization; this is a later phase distinct from backup.

# 02 Visual identity and interaction design

## Visual direction

Use a clean, restrained, premium-finance visual system. Preserve the previously selected visual references: warm light surfaces, forest green and sage accents, deep charcoal dark surfaces, clear typography and generous spacing. Avoid generic AI-dashboard styling, heavy gradients, decorative illustrations and excessive cards.

| **Token**        | **Light theme**       | **Dark theme**         |
|------------------|-----------------------|------------------------|
| Background       | \#F7F8F6              | \#151916               |
| Surface          | \#FFFFFF              | \#222B25               |
| Primary accent   | Forest green \#244A35 | Muted forest green     |
| Secondary accent | Sage \#A5C4A9         | Sage \#A5C4A9          |
| Primary text     | Charcoal \#202923     | Soft off-white         |
| Dividers         | Subtle grey-green     | Subtle dark grey-green |

## Theme behaviour

- Provide Light, Dark and Follow system options.

- Persist the user preference across app restarts.

- Apply the theme to all screens, charts, dialogs, onboarding, settings and notifications where the OS permits.

- Respect Android reduced-motion and system accessibility settings.

## Twelve selectable app-icon concepts

Keep the twelve generated logo directions as the app-icon collection: Growth, Wallet, Analytics, Layers, Connections, Security, Fourfold, Compass, Continuity, Progress, Stack and Home Finance.

The original 3 × 4 icon concept sheet is shown on the cover. Export each chosen design as a separate Android adaptive icon asset, including light/dark and monochrome variants.

## Icon selection requirements

- Settings → Appearance → App icon opens the 12-icon gallery.

- Show selected state, preview and Restore default action.

- Persist selection. Use Android activity-alias or another supported launcher-icon mechanism and validate launcher behaviour on target devices.

- Prepare foreground/background and monochrome variants where required by Android adaptive icon conventions.

- Keep navigation icons independent from the launcher-icon choice.

# 03 Navigation and screen specifications

## Primary navigation

> **Four destinations only**
>
> Home · Activity · Accounts · Insights. Settings is opened from a gear icon in the top-right corner; it is not a bottom-navigation destination.

## Animated pill bar

- Use a rounded pill-shaped bottom navigation container.

- The active destination is shown using a white pill that slides between tabs.

- Animate a restrained shrink-then-expand transition during tab changes; the icon and label move/transition together.

- Use smooth, short motion with no bounce or overshoot.

- Maintain the selected destination when opening and closing detail screens.

- Respect reduced-motion settings and provide a non-animated state.

## Screen 1 — Home

- Total net worth, with clear indication that values depend on the imported/entered account data.

- Money in and money out for the selected period.

- Recent transactions and transactions awaiting category review.

- Account balance snapshots, credit card outstanding and upcoming bill/FD dates.

- A short, explainable insight section; do not overload the first screen.

## Screen 2 — Activity

- Unified ledger for income, expenses, internal transfers, card purchases, repayments, refunds, cash withdrawals and FD events.

- Search, date range, account, category, merchant and transaction-type filters.

- Editable transaction details: amount, date, merchant, category, account, type, notes and tags.

- Source/provenance and duplicate/reconciliation status.

- Manual transaction creation and correction.

## Screen 3 — Accounts

- Bank and cash accounts with nickname, type, opening balance and calculated balance.

- Credit-card accounts with limit, statement, outstanding amount, due dates and payment history.

- Fixed deposits with principal, rate, start date, maturity date and maturity value.

- Account-specific transaction history and transfer relationships.

## Screen 4 — Insights

- Monthly income versus expenses and category breakdown.

- Merchant-level spending, monthly comparison and recurring items.

- Credit utilization trends, interest income and savings patterns.

- Unusual or changed spending alerts that explain the underlying transactions.

# 04 Onboarding, permissions and data sources

## Guided onboarding sequence

1.  Welcome: explain the app, local-first design and privacy approach.

2.  Firebase account: sign in with Google/Firebase Authentication if cloud backup is enabled.

3.  Gmail: explain read-only mailbox scope and open Google OAuth consent.

4.  Bank notifications: explain NotificationListenerService and allow selection of banking apps.

5.  App notifications: request POST_NOTIFICATIONS where required for transaction prompts and reminders.

6.  Application lock: offer BiometricPrompt/device credentials.

7.  Backup setup: explain encrypted backup and require recovery-key setup before enabling recoverability.

8.  Initial import: choose a date range, process enabled sources, identify accounts and review records.

## Source connectors

| **Source**            | **Mechanism**                          | **Important constraint**                                                                                                                                                               |
|-----------------------|----------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Gmail                 | Gmail API + Google OAuth               | gmail.readonly is restricted; mailbox scope is broader than bank-only messages. Filter locally; public distribution requires applicable verification and possible security assessment. |
| Banking-app alerts    | Android NotificationListenerService    | User grants notification access in Android Settings. Filter by explicitly selected package names and discard unrelated notifications.                                                  |
| SMS                   | Avoid dependence on broad inbox access | READ_SMS/RECEIVE_SMS are restricted by Google Play policy. Eligibility and review apply; support share/import alternatives.                                                            |
| Statements/reports    | Android Storage Access Framework       | User explicitly selects PDF/CSV files; never request broad storage access.                                                                                                             |
| App-generated prompts | POST_NOTIFICATIONS                     | Request runtime permission on Android versions that require it; app remains usable when declined.                                                                                      |

> **Permission rule**
>
> Explain each permission before requesting it. Ask only when the associated feature is enabled. A declined optional permission must not block the rest of the app. Provide a central status and revoke/manage path in Settings.

## Initial import safeguards

- Allow a limited initial date range and show expected processing scope.

- Filter financial messages before persisting data.

- Do not store unrelated email or notification content.

- Deduplicate overlapping source events and keep source identifiers for audit.

- Show an import summary and let the user review uncertain records.

# 05 Transaction processing and categorization

## Unified processing pipeline

1.  Source adapters collect only authorized emails, selected app notifications and user-imported files.

2. Local filtering recognizes bank/payment sources and relevant transaction content.

3. Deterministic parsers extract amount, currency, transaction date, merchant, account suffix, reference and direction.

4. On-device AI is used only when deterministic parsing or categorization is ambiguous.

5. Reconciliation matches email, notification and statement evidence for the same event.

6. Validation checks required fields, plausible sign/direction, account association and transaction type.

7. The normalized transaction is stored in the encrypted local ledger with provenance and review state.

## Payment categorization notification

When an outgoing payment is detected and its category is unknown or the user has enabled “Ask me after every expense”, send a local notification. The notification should show a minimal merchant/amount/account summary and offer category selection or an app deep link.

- Categories: Shopping, Food & Dining, Groceries, Transport, Entertainment, Bills & Utilities, Healthcare, Education, Travel, Cash, Fees and Other.

- Allow custom categories and subcategories.

- Allow the user to correct merchant, account, amount, date and transaction type.

- Offer “Remember this merchant’s category” as an explicit choice.

- Store user corrections separately and give them precedence over model predictions.

- Notification text should be privacy-safe on the lock screen by default.

## Deduplication and provenance

Use bank transaction ID/UTR where available, along with source message IDs, account identity, amount, currency and timestamp. A single financial event may have multiple source records. Store one normalized transaction linked to multiple source events. Avoid relying only on amount and approximate time.

## Manual correction policy

Every transaction is editable. Preserve an audit record of original imported values and subsequent user changes. A correction must update dependent totals and reports. Do not silently overwrite an explicit user correction with a later AI classification.

# 06 Financial accounting rules

## Transaction classification

| **Event**                     | **Ledger treatment**                     | **Avoid**                                             |
|-------------------------------|------------------------------------------|-------------------------------------------------------|
| UPI/bank debit to merchant    | Expense                                  | Do not classify as transfer without evidence.         |
| Salary/incoming payment       | Income                                   | Do not count own-account incoming transfer as income. |
| Transfer between own accounts | Internal transfer                        | Do not count as expense or income.                    |
| Credit-card purchase          | Expense + card liability increases       | Do not wait for card bill payment to record spending. |
| Credit-card bill payment      | Liability settlement                     | Do not add a second expense.                          |
| Refund/reversal               | Reverse or adjust original expense       | Do not classify refund as unrelated salary/income.    |
| FD deposit                    | Move value from bank asset to FD asset   | Do not classify full principal as spending.           |
| FD maturity                   | Return of principal + interest component | Do not treat returned principal as new income.        |
| FD interest credited          | Interest income                          | Do not count principal again.                         |
| Cash withdrawal               | Transfer from bank to tracked cash       | Do not automatically count withdrawal as consumption. |
| Bank fee/GST                  | Expense linked to account                | Do not omit small charges.                            |

## Core calculation

> **Net worth**
>
> Net Worth = Total Assets − Total Liabilities. Assets may include verified bank balances, tracked cash and fixed deposits. Liabilities may include credit-card outstanding and other manually tracked debts.

## Balance confidence

- Distinguish imported/estimated balance from a confirmed balance or statement balance.

- Record opening balances and their effective dates.

- Never claim a live bank balance without an authorized live data source.

- Show “last updated” and source for balance snapshots.

- Flag mismatches between ledger-derived and statement balances for review.

# 07 Accounts, credit cards, CIBIL and FDs

## Bank and cash accounts

- Account nickname, bank/provider, account type and optional masked account identifier.

- Opening balance and effective date.

- Transactions grouped by account.

- Calculated balance, last confirmed balance and last synchronization timestamp.

- Source and confidence label for each balance.

## Credit card records

- Card issuer/nickname, credit limit and optional masked identifier.

- Current outstanding, available credit and utilization.

- Statement generation date, statement balance, minimum due and payment due date.

- Purchase ledger, refunds, fees and reversals.

- Every repayment: amount, date, source bank account, confirmation and linked statement.

- Partial payment handling: reduce outstanding by the paid amount; do not mark the full statement paid unless fully settled.

- Payment status must be based on transaction evidence, not an AI guess.

## CIBIL tracking

- Store score snapshots with retrieval date and source.

- Allow manual score entry and secure user-selected PDF report import.

- Maintain historical score chart and report date.

- Track report factors where available: payment history, utilization, credit age, enquiries and open/closed accounts.

- Do not fabricate a CIBIL score from app spending data or claim live CIBIL integration without authorization.

## Fixed deposits

- Bank/provider, principal, interest rate, tenure, start date and maturity date.

- Compounding convention and payout type, when available.

- Maturity value, interest earned, renewal status and linked receiving account.

- FD deposit and maturity must be represented as asset movements with separate interest income.

- Allow manual entry and corrections when email extraction is incomplete.

# 08 Local AI architecture

Use an English-only, approximately 1B-parameter on-device model as a controlled language-understanding fallback. The model must not be the accounting engine and must not receive unrestricted access to the inbox or database.

## Candidate model and runtime

| **Item**        | **Initial target**                                         |
|-----------------|------------------------------------------------------------|
| Model candidate | Gemma 3 1B IT, quantized INT4 artifact where compatible    |
| Runtime         | LiteRT-LM or a verified compatible LiteRT runtime/artifact |
| Context         | Start at 2K–4K tokens; benchmark before increasing         |
| Execution       | On device, on demand                                       |
| Network         | No network required for inference                          |
| Fallback        | Kotlin/regex parsers and manual review                     |
| Memory          | Measure peak RAM and latency on actual target phones       |

> **Compatibility gate**
>
> Do not assume every Android device supports the selected accelerator or model bundle. Verify the exact model artifact, runtime, licence, English extraction quality, peak memory, latency, thermal behaviour and release-build compatibility before locking the model.

## Post-install model download and lifecycle

The model must **not be included in the base APK or downloaded during the initial app installation**. Keep the initial application download small and make AI an optional capability that the user can add later.

### Preferred delivery for Google Play releases

- Package the compatible `.litertlm` artifact in a separate **Play for On-device AI** pack.
- Configure the pack for **on-demand** delivery, not install-time delivery. The user starts the download from onboarding or Settings after seeing the approximate download size and storage requirement.
- Use the Play `AiPackManager` API to request the pack, observe download progress, handle Wi-Fi waiting or user confirmation, and obtain the model's installed file path after the pack reaches `COMPLETED`.
- Initialize LiteRT-LM from the downloaded model path on a background dispatcher; never load the model or block the main UI thread during download or initialization.
- Keep runtime cache files in an app-writable cache directory, not in the read-only AI pack directory.

This keeps the model out of the base install experience, although the model asset is still part of the Play App Bundle and is delivered separately by Google Play. Verify current Play AI Pack requirements, size limits and device targeting at release time.

### User experience

- On first use of an AI feature, explain that an additional model download is required and show its measured size.
- Offer **Download AI model**, **Not now**, and a Wi-Fi-only preference. Do not start a large download silently.
- Show progress, downloaded/total bytes, pause/cancel where supported, retry after failure and a clear offline fallback.
- Save the verified model in the managed app/Play pack location. Record model version, artifact identifier and checksum in local settings.
- Verify the downloaded artifact against a trusted manifest/checksum before making it available to inference.
- Keep the previous working model until an updated model is completely downloaded and verified; then switch versions atomically.
- Provide **Delete downloaded AI model** in Settings to reclaim storage. Deleting the model must not delete transactions or disable non-AI finance features.
- If the user skips the download, has insufficient storage, has no network, or uses an unsupported device, the app remains fully usable with deterministic parsers, merchant rules and manual review.

### Distribution fallback

For private/sideloaded distribution where Play AI Packs are unavailable, a separately hosted, versioned model artifact may be downloaded directly into app-private storage. If Firebase Storage is used, enforce per-user or public-artifact access intentionally, verify a signed/checksummed manifest, support resumable downloads, and account for Blaze storage/egress charges. Do not treat Firebase Storage as automatically free.

### Model licensing

The selected Gemma artifact carries Gemma terms. Review and comply with the applicable model licence, notices and redistribution conditions before packaging or hosting the model for users. The LiteRT Community model repository requires users to review/accept the Gemma licence to access its files.

### Official implementation references

- [LiteRT-LM Android guide — model delivery with Play for On-device AI](https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md#delivering-the-model-on-android-with-play-for-on-device-ai)
- [LiteRT-LM Android documentation](https://developers.google.com/edge/litert-lm/android)
- [LiteRT Community Gemma 3 1B IT model repository and licence information](https://huggingface.co/litert-community/Gemma3-1B-IT)

The model file size must be read from the exact release artifact and displayed to the user; do not hardcode an estimated size from another quantization or hardware-specific build.

## AI responsibilities

- Understand unfamiliar transaction descriptions and structured message formats.

- Suggest merchant and spending categories.

- Extract FD notice fields from locally processed content.

- Explain spending summaries computed by local SQL queries.

- Answer natural-language questions using a narrow, read-only financial-data interface.

## AI restrictions

- No raw financial message transmission to external LLM APIs by default.

- No access to OTPs, passwords, PINs, CVVs or authentication secrets.

- No direct writes to ledger tables.

- Model output must pass schema validation and deterministic financial checks.

- User-confirmed corrections override model output.

- Unload the model when idle and provide a low-memory fallback.

# 09 Local data model

Use Room as the persistence layer and SQLCipher for database encryption. Keep entities normalized and link a normalized financial transaction to one or more source events.

| **Entity/table**    | **Purpose**                                                                                    |
|---------------------|------------------------------------------------------------------------------------------------|
| accounts            | Bank, cash and other asset accounts; masked identifiers, type, opening and confirmed balances. |
| transactions        | Normalized income, expense, transfer, card, FD and fee events.                                 |
| transaction_sources | Gmail message, notification and imported-file references linked to normalized transactions.    |
| categories          | System and user-defined categories/subcategories.                                              |
| merchant_rules      | User-approved merchant-to-category preferences.                                                |
| credit_cards        | Card limits, issuer, masked identity and outstanding snapshots.                                |
| card_statements     | Statement balances, minimum due and due dates.                                                 |
| card_payments       | Repayment history linked to card, account and statement.                                       |
| fixed_deposits      | Principal, rate, dates, maturity and payout details.                                           |
| cibil_snapshots     | Dated score and report source records.                                                         |
| budgets             | Optional category spending limits.                                                             |
| app_settings        | Persistent preferences and feature toggles.                                                    |
| audit_events        | User edits, categorization overrides and important data changes.                               |
| backup_manifest     | Local backup IDs, timestamps, schema and verification status.                                  |

## Transaction field minimum

Each normalized transaction should include: UUID, amount, currency, direction, transaction type, merchant/description, category ID, account ID, transaction date, source type, source reference, categorization state, reconciliation state, creation/update timestamps and deletion state. Keep raw message content out of the transaction table.

## Schema migrations

- Version the Room schema and backup format separately.

- Test upgrades from every supported previous schema.

- Validate a restored database before making it active.

- Keep backup metadata sufficient to choose a compatible restore path.

# 10 Security and privacy architecture

## Data protection layers

| **Layer**      | **Implementation**                                                                      |
|----------------|-----------------------------------------------------------------------------------------|
| Authentication | Firebase Authentication; Google sign-in where enabled.                                  |
| App lock       | Android BiometricPrompt/device credential; optional inactivity lock.                    |
| Local database | Room + SQLCipher; encryption key protected by Android Keystore.                         |
| Backup file    | Client-side AES-256-GCM encryption before upload.                                       |
| Recovery       | User-controlled recovery secret/key wrapping; not stored in plaintext in Firebase.      |
| Transport      | HTTPS/TLS for Gmail/Firebase and backup transfers.                                      |
| Backend access | Firebase Security Rules, authenticated ownership and App Check.                         |
| Diagnostics    | Crash reports and logs must exclude message bodies, financial amounts, tokens and keys. |

## Key-management design

- Generate a random backup data-encryption key (DEK).

- Store a device-protected copy using Android Keystore.

- Create a separate recovery-key wrapper so the backup can be restored after reinstall or device loss.

- Derive a wrapping key from a high-entropy user recovery secret using a suitable password-based KDF (for example, Argon2id where a reviewed Android implementation is available); store salt and KDF parameters, never the secret.

- Use authenticated encryption and versioned key metadata.

- If the device key and recovery secret are both lost, encrypted backups are unrecoverable; explain this during setup.

## Mandatory privacy rules

- Never collect bank passwords, UPI PINs, OTPs, card PINs or CVVs.

- Filter unrelated email and notifications before persistence.

- Do not store more source content than needed; define retention and deletion behaviour.

- Mask sensitive information in notifications and app switcher previews.

- Provide disconnect/revoke controls for every source.

- Provide export and complete local/cloud deletion flows.

- Keep user corrections and important financial changes auditable.

- Do not describe the system as end-to-end encrypted unless all key flows and metadata are demonstrably protected from server access.

# 11 Firebase architecture and encrypted backup

## Firebase services

| **Service**              | **Purpose**                                                                                          |
|--------------------------|------------------------------------------------------------------------------------------------------|
| Firebase Authentication  | User identity and authorization for cloud backup.                                                    |
| Cloud Storage            | Encrypted backup blobs only.                                                                         |
| Cloud Firestore          | Backup manifests, schema version, size, timestamps and sync status; not plaintext financial history. |
| Firebase App Check       | Reduce unauthorized client access to Firebase resources.                                             |
| Crashlytics              | Crash diagnostics with sensitive logging disabled.                                                   |
| Firebase Cloud Messaging | Optional notifications for sync events or cross-device status; not required for local transactions.  |

## Storage layout

Use a per-user object namespace. Example: finance-backups/{firebase_uid}/history/{backup_id}.enc. Store only encrypted backup blobs in Cloud Storage. Keep a small manifest in Firestore with backup ID, object path, timestamp, schema version, size, checksum, encryption version and verification state.

## Backup creation

1. Create a consistent SQLite/SQLCipher snapshot using the supported backup/export mechanism; account for WAL state and run integrity checks.

2. Compress where appropriate, then encrypt locally with AES-256-GCM using a fresh nonce and versioned metadata.

3. Calculate a checksum and include authenticated metadata.

4. Upload under the authenticated user namespace and verify successful object creation.

5. Update the Firestore manifest only after upload verification; retain multiple verified restore points and never delete the last good backup before a replacement is verified.

## Restore process

1. Authenticate and list available backup manifests; download the selected encrypted blob.

2. Check expected size, checksum and authenticated-encryption tag before accepting the backup.

3. Obtain the device key or user recovery secret and unwrap the backup key locally; never send recovery material to Firebase.

4. Decrypt to a temporary file, validate schema version and run SQLCipher integrity checks.

5. Create a safety snapshot of the current database if readable; restore atomically, run supported migrations and resume processing.

## Recovery cases

| **Scenario**                 | **Expected behaviour**                                                        |
|------------------------------|-------------------------------------------------------------------------------|
| Database corruption          | Stop writes, detect integrity failure and offer last verified backup restore. |
| App data deleted/reinstalled | Sign in, retrieve backup list, supply recovery secret and restore.            |
| New device                   | Authenticate, download encrypted backup and recover using user-held secret.   |
| Offline mode                 | Continue local financial tracking; queue backup until connectivity returns.   |
| Bad/incomplete backup        | Reject it; preserve current database and prior verified backups.              |

## Retention and cost controls

- Initial policy: latest verified backup plus a small rolling history; make retention configurable.

- Schedule backups through WorkManager with network and charging constraints.

- Support manual Backup now, Download and Restore.

- Monitor Firebase Storage, Firestore and network usage in the Blaze project.

- Create billing budgets/alerts, but understand alerts are not hard spending caps.

- A zero-monthly-cost target is not guaranteed on Blaze; usage beyond current no-cost allowances can be billed. Confirm current bucket pricing and quotas in Firebase Console before release.

# 12 Settings and user controls

| **Settings area**      | **Controls**                                                                                                                            |
|------------------------|-----------------------------------------------------------------------------------------------------------------------------------------|
| Appearance             | Light / Dark / System; 12 app-icon picker; restore default.                                                                             |
| Transaction automation | Auto-categorize; ask after every expense; ask only when uncertain; remember merchant category; transfer detection; duplicate detection. |
| Notifications          | Transaction prompts; bill reminders; FD maturity alerts; CIBIL reminders; privacy-safe lock-screen display.                             |
| Connected sources      | Connect/disconnect Gmail; select banking-app notification sources; permissions status; last sync; sync now.                             |
| AI preferences         | Enable/disable local AI; model download status/progress; download over Wi-Fi only; download/retry/cancel; model version and checksum; delete model; low-memory fallback. |
| Privacy & Security     | Biometric lock; permission status; encrypted database status; key/recovery management; app lock timeout.                                |
| Backup & Sync          | Automatic backup; Wi-Fi only; charging only; schedule; history; download; restore; recovery secret; storage usage.                      |
| Data management        | Export records; edit/import history; delete source data; delete selected records; delete all local/cloud data.                          |
| About                  | Version, licences, privacy policy, open-source notices and support information.                                                         |

> **Setting behaviour**
>
> Every switch must persist and control a real feature. Disabling a source stops future ingestion but should not silently delete previously imported ledger records. Deletion must be a separate, explicit action.

# 13 Development roadmap

| **Phase**              | **Scope**                                                                                                | **Exit condition**                                                                  |
|------------------------|----------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------|
| 1\. Product foundation | Design tokens; light/dark themes; four-tab pill navigation; top-right Settings; launcher icon switching. | All primary screens navigate correctly; theme and icon preferences persist.         |
| 2\. Local ledger       | Room + SQLCipher; accounts; transactions; categories; manual CRUD; audit log.                            | Create/edit/delete/reopen transactions; DB encryption and migration tests pass.     |
| 3\. Source ingestion   | Gmail OAuth; notification listener; file import; filtering and source provenance.                        | Permission denial handled; financial messages parsed; unrelated messages discarded. |
| 4\. Reconciliation     | Deduplication; account matching; transfer logic; user review and merchant rules.                         | Same event from multiple sources yields one ledger transaction.                     |
| 5\. AI integration     | On-demand model delivery after install; quantized English model; schema-constrained extraction; download UX; category suggestions; memory benchmarks. | Model downloads only after user action, verifies successfully, meets memory/latency targets and parser fallback works. |
| 6\. Financial modules  | Credit cards; statements; repayments; CIBIL snapshots; FDs; net worth and insights.                      | Accounting test cases reconcile correctly.                                          |
| 7\. Firebase backup    | Auth; Storage; Firestore manifests; App Check; encrypted backup/restore.                                 | Restore tested after reinstall and on a second device using recovery secret.        |
| 8\. Hardening/release  | R8; security review; privacy documentation; Play policy review; accessibility; regression tests.         | Release build passes functional, privacy, permission and recovery gates.            |

## Recommended implementation order

Build and verify the local ledger before enabling automation. Prove source ingestion and accounting correctness before expanding AI. Implement backup recovery before storing important financial history in the application. Treat the visual system as a parallel workstream, not a substitute for data integrity.

# 14 Acceptance tests, risks and release gates

## Acceptance checklist

| **Test case**                                          | **Expected result**                                                           |
|--------------------------------------------------------|-------------------------------------------------------------------------------|
| Same payment appears in email and banking notification | One normalized transaction linked to both source events.                      |
| User changes category                                  | Correction persists and overrides future AI predictions for that transaction. |
| Merchant rule enabled                                  | Matching merchant is categorized according to the saved rule.                 |
| Own-account transfer                                   | No artificial expense or income; both account sides reconcile.                |
| Credit-card purchase                                   | Expense is recorded and card liability increases.                             |
| Credit-card repayment                                  | Liability decreases; no second expense is created.                            |
| Partial repayment                                      | Remaining statement/outstanding amount remains visible.                       |
| Refund                                                 | Original expense is reversed/adjusted and linked.                             |
| FD deposit/maturity                                    | Principal movement and interest income are separated.                         |
| CIBIL score entry                                      | Score stored with date and source; no inferred score.                         |
| Database corruption                                    | App rejects damaged DB and offers verified restore.                           |
| Reinstall/new device                                   | Backup restores using account authentication and recovery secret.             |
| Offline mode                                           | Local transactions continue; cloud backup waits for connection.               |
| AI model not downloaded / offline / low memory          | Deterministic parser and manual review continue; app remains usable.           |
| Model download interrupted or corrupted                 | Resume/retry where supported; reject unverified artifact; no partial model is activated. |
| Model update fails                                      | Keep the previous verified model available.                                   |
| User deletes downloaded model                           | AI becomes unavailable; financial ledger and non-AI features remain intact.   |
| Connector disabled                                     | Future ingestion from that source stops.                                      |
| Theme/icon changed                                     | Preference persists after restart.                                            |
| R8 release build                                       | Room, SQLCipher, OAuth, Firebase and model integrations still work.           |

## Key risks and mitigations

| **Risk**                               | **Mitigation**                                                                                               |
|----------------------------------------|--------------------------------------------------------------------------------------------------------------|
| Gmail restricted-scope verification    | Validate intended distribution model early; use OAuth least privilege and local filtering.                   |
| SMS access rejected by Play            | Do not make broad SMS access a core dependency; rely on notifications, Gmail and user imports.               |
| Notification contents vary by bank app | Build per-source parsers, confidence/review states and manual correction.                                    |
| Duplicate/misclassified money movement | Reference-based reconciliation and explicit accounting rules.                                                |
| Small model exceeds device RAM         | Benchmark target phones; load on demand; deterministic fallback.                                             |
| Recovery secret lost                   | Require confirmation during setup; explain unrecoverability if both device key and recovery secret are lost. |
| Firebase usage causes bill             | Monitor quotas, configure budgets/alerts, lifecycle retention and manual cost review.                        |
| Backup snapshot inconsistent           | Use SQLite/SQLCipher consistent backup mechanism and verify before upload.                                   |

> **Release gate**
>
> Do not call the application production-ready until transaction reconciliation, key recovery, database corruption recovery, permission denial paths, Gmail policy readiness and Firebase security rules have been tested on real devices.

# Appendix A Implementation decisions

| **Decision**         | **Current baseline**                                                            |
|----------------------|---------------------------------------------------------------------------------|
| Platform             | Android-first; Kotlin + Jetpack Compose.                                        |
| Bottom navigation    | Four destinations: Home, Activity, Accounts, Insights.                          |
| Settings             | Top-right gear icon; no Settings tab.                                           |
| Navigation motion    | Rounded pill; white active indicator; slide plus subtle shrink/expand.          |
| Appearance           | Light, Dark and System.                                                         |
| Launcher icons       | All 12 generated logo concepts retained in icon gallery.                        |
| Primary data sources | Gmail API, selected banking-app notifications, user-selected statement imports. |
| SMS strategy         | Do not rely on unrestricted SMS inbox permission for Play distribution.         |
| AI                   | English-only 1B-class local model candidate; parser-first architecture; on-demand post-install model delivery. |
| Local storage        | Room + SQLCipher.                                                               |
| Cloud                | Firebase Authentication, Cloud Storage and Firestore metadata; App Check.       |
| Backup encryption    | Client-side AES-256-GCM; user-controlled recovery path.                         |
| Cost objective       | Target ₹0 recurring infrastructure spend; Blaze overages remain possible.       |

## Implementation caveats

- Exact Android API behaviour, Gmail OAuth scope requirements, Firebase quotas/pricing, Play AI Pack availability and requirements, model artifact compatibility and licence terms must be revalidated at implementation and release time.

- The generated logo sheet is a visual concept reference. Production launcher icons require separate, correctly sized adaptive icon assets and visual QA.

- This document is a product and engineering plan, not a security audit, legal opinion, deployment record or guarantee of zero cost.
