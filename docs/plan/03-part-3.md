# Part 3 — Encrypted Firebase Backup, Recovery & Release Hardening

**Covers:** Plan Sections `10` (backup encryption & diagnostics), `11`, `12` (Backup & About), `14`, and Roadmap Phases `7` and `8`.  
**Prerequisites:** See [00-prerequisites.md](./00-prerequisites.md#before-part-3-encrypted-firebase-backup--hardening).

Make financial history safely recoverable across reinstalls, database corruption, and new phones, then harden the release build.

---

## 1. Local Encrypted Backup & Key Management (Build Locally First)

**Optimization:** Build and verify the full snapshot, encryption, recovery-secret wrapping, and restore pipeline against a **local file** before wiring Firebase.

- **Key Management:**
  - Generate a random backup Data Encryption Key (DEK).
  - Store a device-protected copy in Android Keystore.
  - Wrap a second copy of the DEK using a user-supplied high-entropy **recovery secret** derived via Argon2id (store salt and KDF parameters with versioned metadata; never store or upload the plaintext secret).
  - Clearly warn the user during setup: if both the device key and recovery secret are lost, encrypted backups cannot be recovered.
- **Consistent Snapshot & Encryption:**
  1. Create a consistent SQLite/SQLCipher snapshot accounting for WAL state and run SQLite integrity checks.
  2. Gzip-compress the snapshot (reduces Firebase storage and egress).
  3. Encrypt locally using `AES-256-GCM` with a fresh nonce and versioned authenticated metadata.
  4. Compute the SHA-256 checksum of the encrypted payload.

---

## 2. Firebase Architecture & Cost Controls

- **Services:**
  - **Firebase Authentication:** Google Sign-In for per-user ownership.
  - **Cloud Storage:** Encrypted blobs only at `finance-backups/{firebase_uid}/history/{backup_id}.enc`.
  - **Cloud Firestore:** Small backup manifests only (backup ID, object path, timestamp, schema version, size, checksum, encryption version, verification state — never plaintext financial records).
  - **Firebase App Check:** Use the **Debug Provider** for personal builds so security rules stay enforced without Play Integrity setup.
  - **Crashlytics:** Crash reporting with message bodies, amounts, tokens, and keys strictly excluded.
- **Upload & Retention Flow:**
  - Upload encrypted blob → verify object creation → update Firestore manifest last.
  - Keep a rolling retention window of **3–5 verified backups** (configurable). Never delete the last verified backup before a new one succeeds.
  - Schedule automatic backups via `WorkManager` with **Wi-Fi only** and **charging only** defaults to keep Firebase costs at ₹0.
  - Provide manual **Backup now**, **Download**, and **Restore** controls in `Settings → Backup & Sync`.

---

## 3. Atomic Restore & Corruption Recovery

1. Authenticate, list Firestore manifests, and download the selected `.enc` blob.
2. Verify file size, SHA-256 checksum, and `AES-256-GCM` authentication tag before touching the active database.
3. Unwrap the DEK locally using Android Keystore or the user's recovery secret (never send recovery material to Firebase).
4. Decrypt and decompress to a temporary file, validate schema version, and run SQLCipher integrity checks.
5. Take a safety snapshot of the current database (if readable), swap atomically, run supported Room migrations, and resume normal operation.
6. **Corruption Handling:** If the local database fails integrity checks on startup, halt writes immediately and offer restore from the last verified backup.

---

## 4. Release Hardening & Acceptance Verification

- **R8 / ProGuard Build:** Verify that Room, SQLCipher, Google OAuth, Firebase SDKs, and `LiteRT-LM` all work in a minified release APK.
- **Privacy & Hygiene Audit:** Confirm zero secrets in logs/Crashlytics, masked lock-screen notifications, working disconnect/revoke paths, and full local + cloud deletion flows.
- **Accessibility & UX:** Verify reduced-motion mode, dark/light contrast, and system font scaling.
- **About Screen:** Show version, open-source notices, Gemma licence notices, and privacy documentation.

---

## Final Release Gate (Real-Device Acceptance Checklist)

- [ ] **Reinstall recovery:** Uninstall app, reinstall, sign in, enter recovery secret, and verify all accounts, transactions, cards, FDs, and rules restore intact.
- [ ] **Second-device recovery:** Restore verified backup onto a second physical Android device.
- [ ] **Corruption recovery:** Corrupt local DB file intentionally; app detects failure, stops writes, and restores cleanly from last verified backup.
- [ ] **Bad backup rejection:** Truncated or tampered `.enc` blob is rejected without harming the active database.
- [ ] **Offline continuity:** Local tracking works offline; backup queues and succeeds once Wi-Fi returns.
- [ ] **Security rules check:** Unauthenticated or cross-user Storage/Firestore access is denied.
- [ ] **R8 release build:** All core flows (ledger, Gmail, notifications, local AI fallback, encrypted backup/restore) pass on the minified release APK.
