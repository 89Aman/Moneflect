# Part 1 — App Foundation, Encrypted Local Ledger & Financial Modules

**Covers:** Plan Sections `00–03`, `06–07`, `09`, local security in `10`, Settings in `12`, and Roadmap Phases `1`, `2`, and `6`.  
**Prerequisites:** See [00-prerequisites.md](./00-prerequisites.md#before-part-1-foundation-local-ledger--financial-modules).

Build a complete, offline-first personal finance app with verified accounting rules and encrypted local storage before adding automation or cloud sync.

---

## 1. Visual System & Navigation Shell

- **Stack:** Android-first, Kotlin + Jetpack Compose.
- **Design Tokens:**
  - Light theme: Background `#F7F8F6`, Surface `#FFFFFF`, Primary accent `#244A35`, Secondary accent `#A5C4A9`, Primary text `#202923`.
  - Dark theme: Background `#151916`, Surface `#222B25`, Primary accent muted forest green, Secondary accent `#A5C4A9`, Primary text soft off-white.
- **Theme Persistence:** Support Light, Dark, and Follow System across all screens, charts, dialogs, and Settings. Respect Android reduced-motion and accessibility settings.
- **Primary Navigation:** Four destinations only — **Home**, **Activity**, **Accounts**, **Insights**. Open **Settings** from a top-right gear icon (never as a bottom tab).
- **Animated Pill Bar:** Rounded pill container with a sliding white active indicator and subtle shrink-then-expand motion (no bounce or overshoot; non-animated fallback for reduced motion).
- **Launcher Icons (Optimized Order):**
  - Start with 1 default launcher icon during development so `activity-alias` restarts do not slow down testing.
  - At the end of Part 1, add the 12-icon gallery under `Settings → Appearance → App icon` (Growth, Wallet, Analytics, Layers, Connections, Security, Fourfold, Compass, Continuity, Progress, Stack, Home Finance) with preview, selected state, and Restore default.

---

## 2. Encrypted Local Data Model & Security

- **Persistence:** Room + SQLCipher. Protect the database encryption key with Android Keystore.
- **App Lock:** Implement `BiometricPrompt` / device credential lock with optional inactivity timeout and privacy-safe app-switcher previews.
- **Full 14-Table Schema Up Front (Optimization):** Define all 14 entities in Room with `exportSchema = true` on day one to avoid painful migrations in Parts 2 and 3:
  1. `accounts` — bank, cash, and asset accounts; masked identifier, opening balance, effective date, calculated/confirmed balances.
  2. `transactions` — normalized UUID, amount, currency, direction, type, merchant/description, category ID, account ID, date, source type/reference, categorization/reconciliation state, timestamps, soft-delete flag (never store raw message bodies here).
  3. `transaction_sources` — linked source references (Gmail, notification, imported file) for provenance.
  4. `categories` — default system categories plus custom categories/subcategories.
  5. `merchant_rules` — user-approved merchant-to-category rules.
  6. `credit_cards` — issuer, nickname, limit, masked ID, outstanding snapshot.
  7. `card_statements` — statement date, balance, minimum due, due date.
  8. `card_payments` — repayment amount, date, source account, linked statement.
  9. `fixed_deposits` — bank, principal, rate, tenure, start/maturity date, compounding/payout, maturity value, renewal status, receiving account.
  10. `cibil_snapshots` — score, retrieval date, source, optional report factors.
  11. `budgets` — optional category limits.
  12. `app_settings` — persistent toggles and preferences.
  13. `audit_events` — user edits, category overrides, and critical data changes.
  14. `backup_manifest` — local backup IDs, timestamps, schema version, verification state.

---

## 3. Financial Accounting Engine (Unit-Test First)

Write pure Kotlin JVM unit tests for every accounting rule before wiring UI screens:

- **Net Worth:** `Total Assets − Total Liabilities` (Assets: verified bank balances, tracked cash, fixed deposits; Liabilities: credit card outstanding and manually tracked debts).
- **Classification Rules:**
  - Bank/UPI debit to merchant → **Expense**.
  - Salary / external incoming payment → **Income**.
  - Transfer between own accounts → **Internal transfer** (no expense, no income).
  - Credit card purchase → **Expense + card liability increases**.
  - Credit card bill payment → **Liability settlement** (no second expense; partial payments reduce outstanding without marking the statement fully paid).
  - Refund / reversal → **Adjusts or reverses original expense** (never unrelated income).
  - FD deposit → **Asset transfer** from bank to FD (never spending).
  - FD maturity / interest → **Principal return** (asset movement) + separate **Interest income**.
  - Cash withdrawal → **Transfer** from bank to tracked cash.
  - Bank fee / GST → **Expense** linked to account.
- **Balance Confidence:** Label every balance as confirmed, statement-based, or estimated with its last-updated timestamp. Flag ledger-vs-statement mismatches.

---

## 4. Screens & Manual Financial Modules

- **Home:** Net worth snapshot, selected-period money in/out, recent transactions, items awaiting review, account/card snapshots, upcoming bill/FD dates, and a compact SQL-backed insight card.
- **Activity:** Unified searchable/filterable ledger (date, account, category, merchant, type), manual transaction creation, full editing with audit trail, and provenance/reconciliation badges.
- **Accounts:** Bank/cash accounts, credit cards (limit, utilization, statements, repayments), fixed deposits (principal, rate, maturity), and account-level history.
- **Insights:** Monthly income vs. expenses, category breakdown, merchant spending, recurring items, credit utilization trends, interest income, and explainable spending alerts (computed via local SQL queries).
- **CIBIL Tracking:** Manual score entry, dated history chart, and factor tracking. Never fabricate scores from spending data.
- **Settings (Part 1 Scope):** Appearance (theme + 12-icon picker), Privacy & Security (biometric lock, encrypted DB status), and local data management/export.

---

## Exit Gate

- [ ] All 4 primary screens and top-right Settings navigate cleanly; theme and launcher icon persist after app restart.
- [ ] Room + SQLCipher encryption and schema migration tests pass.
- [ ] Pure Kotlin accounting unit tests pass for transfers, card purchases/repayments/partial payments, refunds, FDs, cash withdrawals, and net worth.
- [ ] Manual CRUD for accounts, transactions, credit cards, FDs, and CIBIL snapshots works fully offline and writes audit events.
