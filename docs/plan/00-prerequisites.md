# Moneflect — Prerequisites (Just-in-Time)

**Mode:** Personal / Private First (Option A)  
**Source Plan:** `../../moneflect_product_plan.md`

Prepare only the items needed for the part you are starting. Do not set up cloud or Play Console services on day one.

---

## Before Part 1 (Foundation, Local Ledger & Financial Modules)

- **Android Studio:** Install the latest stable release with Android SDK, Kotlin, and Jetpack Compose build tools.
- **Physical Android Phone (1 minimum):** Connect a real Android device via USB or wireless debugging. Use it to verify `BiometricPrompt`, launcher `activity-alias` icon switching, and real database performance.
- **Adaptive Icon Assets (needed at the end of Part 1):** Export the 12 concept designs from `moneflect_product_plan_assets/logo_concepts.png` into separate Android adaptive icon sets (foreground, background, and monochrome). Start Part 1 with 1 default icon and wire the other 11 at the end of Part 1.

---

## Before Part 2 (Ingestion, Reconciliation & Local AI)

- **Google Cloud Project (Gmail API):**
  - Create a Google Cloud project and enable the **Gmail API**.
  - Configure the OAuth consent screen in **Testing** mode and add your personal Gmail address as a test user.
  - Create an Android OAuth 2.0 client ID for your app package name and debug/release SHA-1 fingerprint.
  - *Why Testing mode:* Keeps `gmail.readonly` free for personal use and avoids Google's restricted-scope verification and CASA security audit.
- **Real Sample Messages:** Collect 5–10 real emails, banking-app notifications, and CSV/PDF statements from the 2–3 banks and credit cards you actually use. Use redacted copies for unit tests.
- **Gemma 3 1B IT Model Access:**
  - Create or sign in to a Hugging Face account.
  - Review and accept the Gemma licence on the LiteRT Community `Gemma3-1B-IT` repository (`https://huggingface.co/litert-community/Gemma3-1B-IT`).
  - Download the target quantized `.litertlm` artifact and record its exact byte size and SHA-256 checksum for direct post-install download verification.
- **Target Device Memory Check:** Confirm available RAM and storage on your physical phone before locking the model context length (start at 2K–4K tokens).

---

## Before Part 3 (Encrypted Firebase Backup & Hardening)

- **Second Physical Android Phone (or clean reinstall plan):** Needed to verify full recovery on a fresh install or second device using your recovery secret.
- **Firebase Project:**
  - Create a Firebase project and register your Android app (`google-services.json` — keep out of public repos).
  - Enable **Firebase Authentication** (Google Sign-In), **Cloud Storage**, **Cloud Firestore**, **Firebase App Check** (Debug Provider for personal builds), and **Crashlytics**.
  - Upgrade to the **Blaze** plan if required for Cloud Storage.
- **Billing Alerts:** Set a low monthly billing budget alert (for example, ₹100) in Google Cloud Billing. Note that alerts notify you but do not hard-cap spend.
- **Firebase Security Rules:** Prepare per-user ownership rules restricting Cloud Storage (`finance-backups/{firebase_uid}/...`) and Firestore manifests strictly to the authenticated `request.auth.uid`.

---

## Deferred Until Public Google Play Release

Skip all of these while building for personal use:

- Google Play Console developer account and Play App Signing.
- Play for On-device AI (`AiPackManager`) bundle delivery.
- Firebase App Check Play Integrity attestation.
- Google restricted-scope OAuth verification and CASA security assessment for `gmail.readonly`.
- Trademark, app-store, and domain clearance for the working name **Moneflect**.
- Public privacy policy hosting and Play Store data-safety declarations.
