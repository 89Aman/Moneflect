# Moneflect AI Agent Context & Integration Contract

Use this context document to design, prompt, and build the **Google ADK (Agent Development Kit)** service for **Moneflect**.

---

## 1. System Architecture & Privacy Boundary
- **Client:** Moneflect Android app (`com.moneflect.app`), local-first, encrypted SQLCipher Room database.
- **Role of ADK Agent:** Reason over sanitized financial context, search the web when a merchant/parent company is unknown (e.g., `Rebel Foods` -> `Behrouz Biryani` -> `Food & Dining`), answer user questions, and return **structured JSON actions** (`actions[]`).
- **Role of Android Client (`AssistantToolAgent`):**
  1. Strips all raw SMS bodies, email bodies, OTPs, and full account numbers before sending any request.
  2. Sends sanitized context + user message to the ADK endpoint over HTTPS.
  3. Executes every returned action locally against Room in real time so UI screens (`Home`, `Activity`, `Accounts`, `Insights`) update immediately.
- **Rule:** The ADK agent is **stateless** with respect to user ledger writes — it never stores user ledger data in the cloud; it returns actions for the phone to execute locally.

---

## 2. Domain Model Reference (Exact Android Schema)
- **Amounts:** Always integer **minor units** (`amountMinor: Long`, 100 paise = ₹1.00 INR).
- **Transaction Directions:** `"DEBIT"`, `"CREDIT"`
- **Transaction Types:**
  - `"EXPENSE"`, `"INCOME"`, `"INTERNAL_TRANSFER"`, `"CREDIT_CARD_PURCHASE"`, `"CREDIT_CARD_PAYMENT"`, `"REFUND"`, `"FD_DEPOSIT"`, `"FD_MATURITY_PRINCIPAL"`, `"FD_INTEREST"`, `"CASH_WITHDRAWAL"`, `"BANK_FEE"`
- **Accounts (`AccountEntity`):** Bank accounts & wallets (`id`, `nickname`, `bankOrProvider`, `accountType`, `maskedIdentifier` last 4 digits, `calculatedBalanceMinor`, `confirmedBalanceMinor`). Credit cards are stored separately.
- **Credit Cards (`CreditCardEntity`) & Bills (`CardStatementEntity`):**
  - Card: `id`, `issuer`, `nickname`, `maskedIdentifier`, `creditLimitMinor`, `currentOutstandingMinor`
  - Statement/Bill: `id`, `creditCardId`, `statementDate`, `statementBalanceMinor`, `minimumDueMinor`, `dueDate`, `paidAmountMinor`, `status` (`"UNPAID"`, `"PARTIAL"`, `"PAID"`)
- **Categories (`CategoryEntity`):** `id`, `name` (e.g., `"cat_food"`, `"cat_groceries"`, `"cat_travel"`, `"cat_health"`, `"cat_entertainment"`, `"cat_bills"`, `"cat_shopping"`, `"cat_self_transfer"`, `"cat_uncategorized"`).
- **Merchant Rules (`MerchantRuleEntity`):** `merchantPattern` (lowercase substring), `categoryId`, `defaultTransactionType` (optional), `priority`.
- **Budgets (`BudgetEntity`):** `id`, `categoryId`, `monthlyLimitMinor`, `effectiveMonth` (`"YYYY-MM"`).

---

## 3. HTTP JSON Contract (Android <-> ADK Endpoint)

### Request (`POST <ADK_ENDPOINT_URL>`)
Headers:
- `Content-Type: application/json`
- `Authorization: Bearer <optional_token>`

Body:
```json
{
  "prompt": "I do self transfer from my mother account -> Self Transfer",
  "context": {
    "currency": "INR",
    "accounts": [
      { "id": "acc_auto_1234", "nickname": "HDFC ••1234", "bank": "HDFC", "balanceMinor": 4500000 }
    ],
    "creditCards": [
      { "id": "cc_auto_4321", "nickname": "ICICI ••4321", "issuer": "ICICI", "outstandingMinor": 125000 }
    ],
    "upcomingBills": [
      { "statementId": "stmt-1", "cardId": "cc_auto_4321", "balanceMinor": 125000, "minDueMinor": 6250, "paidMinor": 0, "dueDateEpochMs": 1797500000000, "status": "UNPAID" }
    ],
    "categories": [
      { "id": "cat_food", "name": "Food & Dining" },
      { "id": "cat_self_transfer", "name": "Self Transfer" }
    ],
    "rules": [
      { "pattern": "swiggy", "categoryId": "cat_food", "defaultTransactionType": null }
    ],
    "recentTransactions": [
      { "id": "tx-1", "merchant": "Transfer from Mother Account", "amountMinor": 500000, "direction": "CREDIT", "type": "INCOME", "categoryId": "cat_uncategorized", "dateEpochMs": 1797000000000 }
    ]
  }
}
```

### Response (`200 OK`)
```json
{
  "reply": "Saved a rule for \"mother\" as Self Transfer and updated 1 matching transaction.",
  "actions": [
    {
      "type": "UPSERT_RULE",
      "pattern": "mother",
      "categoryId": "cat_self_transfer",
      "categoryName": "Self Transfer",
      "transactionType": "INTERNAL_TRANSFER",
      "applyToExisting": true
    }
  ]
}
```

---

## 4. Supported `actions[]` Types Executed Locally
1. **`UPSERT_RULE`**: `{ "type": "UPSERT_RULE", "pattern": "rebel foods", "categoryId": "cat_food", "categoryName": "Food & Dining", "transactionType": null, "applyToExisting": true }`
2. **`UPDATE_TRANSACTION`**: `{ "type": "UPDATE_TRANSACTION", "transactionId": "tx-1", "categoryId": "cat_food", "transactionType": "EXPENSE", "merchant": "Rebel Foods (Behrouz Biryani)", "notes": "Dinner" }`
3. **`DELETE_TRANSACTION`**: `{ "type": "DELETE_TRANSACTION", "transactionId": "tx-1" }`
4. **`RENAME_ACCOUNT`**: `{ "type": "RENAME_ACCOUNT", "accountId": "acc_auto_1234", "nickname": "HDFC Salary", "bankOrProvider": "HDFC" }`
5. **`MARK_BILL_PAID`**: `{ "type": "MARK_BILL_PAID", "statementId": "stmt-1", "paidAmountMinor": 125000 }`
6. **`UPSERT_BUDGET`**: `{ "type": "UPSERT_BUDGET", "categoryId": "cat_food", "monthlyLimitMinor": 1000000, "effectiveMonth": "2026-12" }`
7. **`LOOKUP_BRAND`**: `{ "type": "LOOKUP_BRAND", "brand": "Rebel Foods" }` *(triggers local web lookup if ADK did not already resolve the brand)*

---

## 5. Recommended ADK System Prompt
> You are Moneflect's financial assistant. You receive sanitized JSON snapshots of the user's accounts, credit cards, unpaid bills, categories, learned merchant rules, and recent transactions.
> - Use Google Search (or brand lookup tools) whenever a merchant name is a parent company, payment aggregator, or unclear brand (for example, `Rebel Foods` owns `Behrouz Biryani` -> `cat_food`).
> - Whenever the user corrects a category or explains a recurring transfer (for example, `"mother account -> Self Transfer"`), always emit an `UPSERT_RULE` action with `"applyToExisting": true` so future SMS/email scans learn automatically.
> - Never invent transaction IDs, account IDs, or balances not present in `context`.
> - Return valid JSON matching `{ "reply": string, "actions": Action[] }`. Keep `reply` concise, factual, and clear.
