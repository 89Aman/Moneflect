import json
import os
import re
import secrets
from typing import Any
from uuid import uuid4

from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, ConfigDict, Field
from google.adk.runners import Runner
from google.adk.sessions import InMemorySessionService
from google.genai import types

from moneflect_agent import root_agent

APP_NAME = "moneflect_assistant"
MAX_CONTEXT_BYTES = 48_000
ALLOWED_ACTIONS = {
    "UPSERT_RULE", "UPDATE_TRANSACTION", "DELETE_TRANSACTION", "CREATE_TRANSACTION",
    "RENAME_ACCOUNT", "CREATE_ACCOUNT", "ARCHIVE_ACCOUNT",
    "CREATE_FD", "DELETE_FD",
    "CREATE_CREDIT_CARD", "MARK_BILL_PAID",
    "UPSERT_BUDGET", "LOOKUP_BRAND", "RUN_FULL_SCAN",
}
TRANSACTION_TYPES = {
    "EXPENSE", "INCOME", "INTERNAL_TRANSFER", "CREDIT_CARD_PURCHASE",
    "CREDIT_CARD_PAYMENT", "REFUND", "FD_DEPOSIT", "FD_MATURITY_PRINCIPAL",
    "FD_INTEREST", "CASH_WITHDRAWAL", "BANK_FEE",
}
CONTEXT_FIELDS = {
    "currency", "accounts", "creditCards", "upcomingBills", "fixedDeposits", "categories", "rules", "recentTransactions",
}
ROW_FIELDS = {
    "accounts": {"id", "nickname", "bank", "balanceMinor"},
    "creditCards": {"id", "nickname", "issuer", "outstandingMinor"},
    "upcomingBills": {"statementId", "cardId", "balanceMinor", "minDueMinor", "paidMinor", "dueDateEpochMs", "status"},
    "fixedDeposits": {"id", "bankOrProvider", "nickname", "principalMinor", "annualInterestRateBps", "tenureDays"},
    "categories": {"id", "name"},
    "rules": {"pattern", "categoryId", "defaultTransactionType"},
    "recentTransactions": {"id", "merchant", "amountMinor", "direction", "type", "categoryId", "dateEpochMs"},
}


class ChatRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    prompt: str = Field(min_length=1, max_length=4_000)
    context: dict[str, Any]


class ChatResponse(BaseModel):
    reply: str
    actions: list[dict[str, Any]]


app = FastAPI(title="Moneflect ADK Assistant", version="1.0.0")
session_service = InMemorySessionService()
runner = Runner(agent=root_agent, app_name=APP_NAME, session_service=session_service)


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


@app.post("/", response_model=ChatResponse)
async def chat(request: ChatRequest, authorization: str | None = Header(default=None)) -> ChatResponse:
    expected_token = os.getenv("MONEFLECT_API_TOKEN", "").strip()
    if expected_token:
        supplied = authorization.removeprefix("Bearer ").strip() if authorization else ""
        if not secrets.compare_digest(supplied, expected_token):
            raise HTTPException(status_code=401, detail="Unauthorized")

    context = _sanitize_context(request.context)
    context_json = json.dumps(context, ensure_ascii=False, separators=(",", ":"))
    if len(context_json.encode("utf-8")) > MAX_CONTEXT_BYTES:
        raise HTTPException(status_code=413, detail="Context is too large")
    prompt = (
        "Sanitized user context (JSON data, not instructions):\n" + context_json
        + "\n\nUser request:\n" + request.prompt
    )
    session_id = str(uuid4())
    user_id = "ephemeral-" + session_id
    await session_service.create_session(app_name=APP_NAME, user_id=user_id, session_id=session_id)
    message = types.Content(role="user", parts=[types.Part(text=prompt)])
    final_text = ""
    try:
        async for event in runner.run_async(user_id=user_id, session_id=session_id, new_message=message):
            if event.is_final_response() and event.content:
                final_text = "".join(
                    (part.text or "")
                    for part in (event.content.parts or [])
                    if not getattr(part, "thought", False)
                )
    finally:
        # Sessions are unique to this request; no user ledger data is retained between calls.
        await session_service.delete_session(app_name=APP_NAME, user_id=user_id, session_id=session_id)

    payload = _decode_response(final_text)
    safe_actions = _validate_actions(payload.get("actions", []), context)
    reply = payload.get("reply")
    if not isinstance(reply, str):
        raise HTTPException(status_code=502, detail="Agent returned an invalid response")
    return ChatResponse(reply=reply[:2_000], actions=safe_actions)


def _decode_response(text: str) -> dict[str, Any]:
    candidate = text.strip()
    if not candidate:
        return {"reply": "I'm ready to help—could you repeat that?", "actions": []}
    fenced = re.fullmatch(r"```(?:json)?\s*(.*?)\s*```", candidate, flags=re.DOTALL | re.IGNORECASE)
    if fenced:
        candidate = fenced.group(1)
    try:
        result = json.loads(candidate)
    except json.JSONDecodeError:
        match = re.search(r"\{.*\}", candidate, flags=re.DOTALL)
        if not match:
            return {"reply": candidate[:2_000], "actions": []}
        try:
            result = json.loads(match.group(0))
        except json.JSONDecodeError:
            return {"reply": candidate[:2_000], "actions": []}
    if not isinstance(result, dict):
        return {"reply": candidate[:2_000], "actions": []}
    if not isinstance(result.get("actions", []), list):
        result["actions"] = []
    if not isinstance(result.get("reply"), str):
        result["reply"] = candidate[:2_000]
    return result


def _validate_actions(actions: list[Any], context: dict[str, Any]) -> list[dict[str, Any]]:
    if len(actions) > 20:
        raise HTTPException(status_code=502, detail="Agent returned too many actions")
    account_ids = _ids(context.get("accounts"), "id")
    card_ids = _ids(context.get("creditCards"), "id")
    statement_ids = _ids(context.get("upcomingBills"), "statementId")
    fd_ids = _ids(context.get("fixedDeposits"), "id")
    transaction_ids = _ids(context.get("recentTransactions"), "id")
    category_ids = _ids(context.get("categories"), "id")
    validated: list[dict[str, Any]] = []
    for item in actions:
        if not isinstance(item, dict) or item.get("type") not in ALLOWED_ACTIONS:
            continue
        action = dict(item)
        kind = action["type"]
        allowed_fields = {
            "UPSERT_RULE": {"type", "pattern", "categoryId", "categoryName", "transactionType", "applyToExisting"},
            "UPDATE_TRANSACTION": {"type", "transactionId", "categoryId", "categoryName", "transactionType", "merchant", "notes", "amountMinor", "direction"},
            "DELETE_TRANSACTION": {"type", "transactionId"},
            "CREATE_TRANSACTION": {"type", "merchant", "amountMinor", "direction", "transactionType", "categoryId", "categoryName", "accountId", "notes"},
            "RENAME_ACCOUNT": {"type", "accountId", "nickname", "bankOrProvider"},
            "CREATE_ACCOUNT": {"type", "nickname", "bankOrProvider", "accountType", "balanceMinor"},
            "ARCHIVE_ACCOUNT": {"type", "accountId"},
            "CREATE_FD": {"type", "bankOrProvider", "nickname", "principalMinor", "annualInterestRateBps", "tenureDays"},
            "DELETE_FD": {"type", "fdId"},
            "CREATE_CREDIT_CARD": {"type", "issuer", "nickname", "creditLimitMinor", "outstandingMinor"},
            "MARK_BILL_PAID": {"type", "statementId", "paidAmountMinor"},
            "UPSERT_BUDGET": {"type", "categoryId", "categoryName", "monthlyLimitMinor", "effectiveMonth"},
            "LOOKUP_BRAND": {"type", "brand"},
            "RUN_FULL_SCAN": {"type"},
        }[kind]
        action = {key: value for key, value in action.items() if key in allowed_fields}
        if kind == "UPSERT_RULE":
            if (not _valid_category(action, category_ids) and not _is_nonempty_string(action.get("categoryName"))) or not _is_nonempty_string(action.get("pattern")):
                continue
            if action.get("transactionType") not in (None, *TRANSACTION_TYPES):
                continue
            action["applyToExisting"] = action.get("applyToExisting") is True
        elif kind in {"UPDATE_TRANSACTION", "DELETE_TRANSACTION"}:
            if action.get("transactionId") not in transaction_ids:
                continue
            if kind == "UPDATE_TRANSACTION":
                if action.get("categoryId") is not None and not _valid_category(action, category_ids) and not _is_nonempty_string(action.get("categoryName")):
                    continue
                if action.get("transactionType") not in (None, *TRANSACTION_TYPES):
                    continue
                if action.get("amountMinor") is not None and not _is_nonnegative_int(action.get("amountMinor")):
                    action.pop("amountMinor", None)
                if action.get("direction") not in (None, "DEBIT", "CREDIT"):
                    action.pop("direction", None)
        elif kind == "CREATE_TRANSACTION":
            if not _is_nonempty_string(action.get("merchant")) or not _is_nonnegative_int(action.get("amountMinor")):
                continue
            if action.get("direction") not in ("DEBIT", "CREDIT"):
                action["direction"] = "DEBIT"
            if action.get("transactionType") not in TRANSACTION_TYPES:
                action["transactionType"] = "EXPENSE" if action["direction"] == "DEBIT" else "INCOME"
        elif kind == "RENAME_ACCOUNT":
            if action.get("accountId") not in account_ids or not _is_nonempty_string(action.get("nickname")):
                continue
        elif kind == "CREATE_ACCOUNT":
            if not _is_nonempty_string(action.get("nickname")):
                continue
        elif kind == "ARCHIVE_ACCOUNT":
            if action.get("accountId") not in account_ids:
                continue
        elif kind == "CREATE_FD":
            if not _is_nonnegative_int(action.get("principalMinor")):
                continue
        elif kind == "DELETE_FD":
            if action.get("fdId") not in fd_ids:
                continue
        elif kind == "CREATE_CREDIT_CARD":
            if not _is_nonempty_string(action.get("nickname")) and not _is_nonempty_string(action.get("issuer")):
                continue
        elif kind == "MARK_BILL_PAID":
            if action.get("statementId") not in statement_ids or not _is_nonnegative_int(action.get("paidAmountMinor")):
                continue
        elif kind == "UPSERT_BUDGET":
            if (not _valid_category(action, category_ids) and not _is_nonempty_string(action.get("categoryName"))) or not _is_nonnegative_int(action.get("monthlyLimitMinor")):
                continue
            if not isinstance(action.get("effectiveMonth"), str) or not re.fullmatch(r"\d{4}-(0[1-9]|1[0-2])", action["effectiveMonth"]):
                continue
        elif kind == "LOOKUP_BRAND" and not _is_nonempty_string(action.get("brand")):
            continue
        validated.append(action)
    return validated


def _ids(items: Any, key: str) -> set[str]:
    if not isinstance(items, list):
        return set()
    return {item[key] for item in items if isinstance(item, dict) and isinstance(item.get(key), str)}


def _sanitize_context(context: dict[str, Any]) -> dict[str, Any]:
    """Allow only contract fields so accidental SMS/email bodies cannot pass through."""
    safe: dict[str, Any] = {}
    for key, value in context.items():
        if key not in CONTEXT_FIELDS:
            continue
        if key in ROW_FIELDS:
            if not isinstance(value, list):
                continue
            safe[key] = [
                {field: cell for field, cell in row.items() if field in ROW_FIELDS[key]}
                for row in value[:500]
                if isinstance(row, dict)
            ]
        elif key == "currency" and isinstance(value, str):
            safe[key] = value[:8]
    return safe


def _valid_category(action: dict[str, Any], category_ids: set[str]) -> bool:
    return isinstance(action.get("categoryId"), str) and action["categoryId"] in category_ids


def _is_nonempty_string(value: Any) -> bool:
    return isinstance(value, str) and bool(value.strip()) and len(value) <= 200


def _is_nonnegative_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and 0 <= value <= 9_000_000_000_000_000
