# Moneflect — Privacy Audit & Release Hardening Checklist (Part 3)

**Scope:** Part 3 Release Hardening, Privacy & Hygiene Audit, Firebase Cost/Security Controls, and Real-Device Acceptance Gate.  
**References:** `docs/plan/03-part-3.md`, `docs/plan/00-prerequisites.md`, `moneflect_product_plan.md` (Sections 10, 11, 12, 14), and `hardening/proguard-rules.pro`.

---

## 1. R8 / ProGuard Minified Release Build Verification

Before signing or distributing a release APK/AAB, build with R8 minification and resource shrinking enabled and verify every reflection-sensitive or JNI-backed integration:

1. **Build the minified release variant** using `hardening/proguard-rules.pro`:
   - Confirm `isMinifyEnabled = true` and `isShrinkResources = true` in the application release build type.
   - Inspect generated mapping and usage files (`build/outputs/mapping/release/mapping.txt`) to verify critical classes are preserved.
2. **Verify each critical subsystem on the minified APK (not debug):**
   - **Room & SQLCipher:** Open encrypted local DB, create/edit/delete transactions, run a schema migration, and restart the app. Confirm native SQLCipher libraries and Room `_Impl` generated classes load without `ClassNotFoundException` or `UnsatisfiedLinkError`.
   - **Google OAuth & Firebase Auth:** Sign in with Google, refresh token, disconnect/revoke account, and sign back in.
   - **Firebase Cloud Storage, Firestore, App Check, Crashlytics:** Upload an encrypted `.enc` backup, list Firestore manifests, download and verify a backup, and confirm Crashlytics symbolication works with the R8 mapping file.
   - **Kotlinx Serialization & Crypto / Argon2id:** Serialize/deserialize backup manifests and `KeyBundleMetadata`, derive a wrapping key with Argon2id, and run an AES-256-GCM encrypt/decrypt round-trip.
   - **LiteRT-LM (On-device AI):** Load the downloaded quantized Gemma 3 1B IT `.litertlm` model (or verify deterministic parser fallback when the model is absent or device RAM is low).

---

## 2. Privacy & Hygiene Audit

Run through every item below before cutting a build:

- **Zero Secrets in Repository or APK:**
  - Confirm `google-services.json`, `.env`, `.env.*`, keystores (`*.jks`, `*.keystore`), `*.key`, `*.pem`, `local.properties`, and plaintext recovery secrets are never committed to Git.
  - Confirm no API keys, OAuth client secrets, or App Check debug tokens are hardcoded in source files.
- **Zero Sensitive Data in Logs & Crashlytics:**
  - Audit all `Log.*`, `println`, and `PrivacySafeCrashReporter` calls.
  - Verify message bodies, currency amounts, merchant names, account numbers, UPI PINs, OTPs, CVVs, auth tokens, DEKs, and recovery secrets are strictly excluded or scrubbed before any log or crash report is emitted.
  - Confirm recovery secret byte/char arrays are wiped from memory immediately after Argon2id key derivation.
- **Lock-Screen Notification Masking:**
  - Verify transaction and backup notifications use `NotificationCompat.VISIBILITY_PRIVATE`.
  - Verify the attached `publicVersion` notification displays generic replacement text (e.g., `"New financial activity"`) with **zero** amounts, merchant names, account numbers, or balances on a locked screen.
- **App-Switcher Preview Masking:**
  - Verify `WindowManager.LayoutParams.FLAG_SECURE` can be toggled via `PrivacyHardeningHelpers` so recent-apps screenshots hide sensitive balances and transaction lists.
- **Accurate Privacy Claims (No Overclaiming E2EE):**
  - Confirm the About screen, privacy policy summary, and UI copy state that backups use **client-side AES-256-GCM encryption** before upload with a user-held recovery secret.
  - Do **not** describe the app as "end-to-end encrypted (E2EE)" unless all key flows and cloud metadata (including Firestore manifest fields and timestamps) are demonstrably protected from server access.
- **Disconnect / Revoke & Complete Deletion Flows:**
  - Verify **Disconnect Google Account** revokes/signs out of Firebase Auth without silently deleting local ledger records unless explicitly requested.
  - Verify **Delete All Local & Cloud Data** requires an explicit **two-step confirmation** and removes all Cloud Storage `.enc` blobs, Firestore manifests, local encrypted backups, and local keys.
- **Recovery Secret Unrecoverability Warning:**
  - Verify the recovery secret setup/change flow blocks completion until the user explicitly acknowledges that losing **both** the device key and the recovery secret makes encrypted backups permanently unrecoverable.

---

## 3. Firebase App Check (Debug Provider for Personal Builds)

For personal/private builds (without Play Store / Play Integrity), use the Firebase App Check **Debug Provider** so Cloud Storage and Firestore Security Rules stay enforced:

1. In **Firebase Console → App Check → Apps**, locate the registered Android app and open the overflow menu → **Manage debug tokens**.
2. Install the app on your physical test device with `AppCheckConfigurator` configured to install `DebugAppCheckProviderFactory` in personal/debug builds.
3. Run the app and inspect Logcat for the generated debug secret (`Enter this debug secret into the allow list in the Firebase Console for your project`).
4. Register that debug token in Firebase Console with a clear device label (e.g., `Personal Pixel - Dev`).
5. **Never commit** the debug token to Git or embed it in release builds intended for public distribution.
6. Enable App Check enforcement on **Cloud Firestore** and **Cloud Storage** in Firebase Console, then verify authenticated requests succeed from the registered device and fail from unregistered clients.

---

## 4. Firebase Billing Budget Alerts & Cost Controls

Moneflect targets ₹0 recurring infrastructure spend, but Cloud Storage requires the Firebase **Blaze** plan where overages beyond free-tier allowances are billable:

1. **Create a Billing Budget Alert:**
   - Open **Google Cloud Console → Billing → Budgets & alerts → Create budget**.
   - Select the Firebase project and set a low monthly target (e.g., **₹100** or **$1–$2**).
   - Configure email alert thresholds at **50%**, **90%**, and **100%** of actual and forecasted spend.
   - **Important caveat:** Google Cloud billing alerts **notify** you; they do **not** act as a hard spending cap or automatically stop services.
2. **Verify Client-Side Cost Controls:**
   - Confirm automatic backups run via `WorkManager` with **Wi-Fi only** (`NetworkType.UNMETERED`) and **Charging only** (`setRequiresCharging(true)`) enabled by default.
   - Confirm backups are Gzip-compressed prior to AES-256-GCM encryption to minimize Storage footprint and egress.
   - Confirm the rolling retention window defaults to **3–5 verified backups** and prunes older blobs only **after** a new backup is uploaded and verified.
   - Confirm Firestore stores only small backup manifests (`users/{uid}/backup_manifests/{backupId}`), never individual plaintext transactions.
3. **Pre-Release Quota Check:**
   - Review current Firebase Blaze Storage/Firestore free-tier allowances and bucket pricing in Firebase Console before release.

---

## 5. Self-Hosted OTA Upgrade Security & Distribution Checks

For personal/private builds distributed outside Google Play, `:feature:ota-update` provides self-hosted APK upgrades. Verify all controls below before shipping:

- **HTTPS-Only Manifest & APK Transport:** Confirm `OtaVersionPolicy` and `HttpUrlConnectionOtaDownloader` reject `http://`, `file://`, blank, or malformed URLs.
- **Cryptographic Verification (SHA-256 + Ed25519):**
  - Confirm every downloaded APK is checked for exact `sizeBytes` and constant-time SHA-256 digest match before installation.
  - When a pinned Ed25519 public key is configured for personal releases, confirm `Ed25519SignatureVerifier` verifies `signatureBase64` over the SHA-256 digest and rejects missing or invalid signatures.
- **Downgrade & Compatibility Rejection:** Confirm `manifest.versionCode <= currentVersionCode` and `currentSdkInt < manifest.minAndroidSdk` are rejected cleanly without downloading.
- **Tampered / Partial APK Cleanup:** Confirm any network failure, size mismatch, SHA-256 mismatch, or signature failure deletes the temporary `.part` file in `cacheDir/ota/` immediately so no unverified APK remains on disk.
- **Safe `FileProvider` Installation:** Confirm APK handoff uses `FileProvider.getUriForFile` (`content://` URI with `FLAG_GRANT_READ_URI_PERMISSION`, never `file://`) scoped strictly to `cache-path` `ota/`, and prompts for `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` when `canRequestPackageInstalls()` is false.
- **Background Check Hygiene:** Confirm `OtaCheckWorker` defaults to `NetworkType.UNMETERED` (Wi-Fi only) and any update notification contains zero financial data (generic `"App update available"` copy).
- **Google Play Store Policy Note (`REQUEST_INSTALL_PACKAGES`):** `android.permission.REQUEST_INSTALL_PACKAGES` is restricted on Google Play and **must be removed** (or excluded from the Play product flavor / build variant) if Moneflect is ever distributed publicly on the Play Store.

---

## 6. Accessibility & UX Verification

Verify across all Part 3 screens (`BackupSyncSettingsScreen`, `CorruptionRecoveryScreen`, `AboutScreen`):

- **Dark & Light Theme Contrast:** Check all text, warning banners, switches, and destructive buttons in both Light and Dark themes for readable contrast (WCAG AA minimum 4.5:1 for normal text).
- **System Font Scaling:** Set Android system font size to **Largest (200%)** and display size to **Large**. Confirm no text is clipped, overlapping, or truncated inside fixed-height containers.
- **Reduced Motion Mode:** Enable Android's **Remove animations** accessibility setting (or `LocalReducedMotion = true`). Verify transitions and progress/expand animations collapse to `0ms` duration with no jarring motion.
- **Content Descriptions & Touch Targets:** Verify interactive controls meet the 48dp minimum touch target and provide clear semantic descriptions for TalkBack.

---

## 7. Final Release Gate — Real-Device Acceptance Checklist

Do **not** mark the application release-ready until every item below passes on physical Android hardware:

- [ ] **Reinstall recovery:** Uninstall app, reinstall, sign in with Google, enter recovery secret, and verify all accounts, transactions, cards, FDs, and merchant rules restore intact.
- [ ] **Second-device recovery:** Install on a second physical Android device, sign in, enter recovery secret, and restore the verified backup cleanly.
- [ ] **Corruption recovery:** Corrupt the local SQLCipher DB file intentionally; confirm `DatabaseCorruptionGuard` detects the integrity failure on startup, halts writes immediately, displays `CorruptionRecoveryScreen`, and restores cleanly from the last verified backup.
- [ ] **Bad backup rejection:** Attempt to restore a truncated or tampered `.enc` blob; confirm size/SHA-256/AES-GCM verification rejects it **without** modifying or harming the active local database.
- [ ] **Offline continuity:** Enable Airplane Mode; confirm local financial tracking works uninterrupted, manual/scheduled backup shows queued status, and upload succeeds automatically once Wi-Fi returns.
- [ ] **Security rules check:** Verify unauthenticated requests and cross-user requests (User A attempting to read/write User B's `finance-backups/{uid}/history/*.enc` or `users/{uid}/backup_manifests/*`) are denied by Firebase Security Rules.
- [ ] **Self-hosted OTA upgrade:** Host a signed release manifest + APK over HTTPS, verify update detection, SHA-256 + Ed25519 check, `FileProvider` install prompt, downgrade rejection, and automatic deletion of a tampered APK.
- [ ] **R8 release build:** Verify all core flows (local ledger, Gmail ingestion, banking notifications, local AI fallback, encrypted backup/restore, self-hosted OTA check, disconnect/revoke, and full local + cloud deletion) pass on the minified R8 release APK.
