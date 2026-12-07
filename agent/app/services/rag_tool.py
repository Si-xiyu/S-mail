from __future__ import annotations

from typing import Any

from app.llm.provider import LlmProvider
from app.schemas.plugin import ToolCallRecord
from app.services.hybrid_retriever import HybridRetriever, parse_search_intent
from app.tools.backend_tools import BackendToolClient


class RagTool:
    """Real multi-account Hybrid BM25 + Vector RRF retrieval backed by SmartMail Internal Search."""

    def __init__(
        self,
        backend_tools: BackendToolClient | None = None,
        llm: LlmProvider | None = None,
    ) -> None:
        self.backend_tools = backend_tools or BackendToolClient()
        self.llm = llm
        self.retriever = HybridRetriever()

    def search(
        self,
        user_id: int | str,
        query: str,
        context: dict[str, Any] | None = None,
        plugin_config: dict[str, Any] | None = None,
    ) -> tuple[list[dict[str, Any]], ToolCallRecord, str]:
        context = context or {}
        limit = _coerce_positive_int(context.get("limit"), default=5)
        uid = _coerce_positive_int(user_id, default=0)

        if uid <= 0:
            return (
                [],
                ToolCallRecord(
                    tool="rag_tool",
                    status="FAILED",
                    input={"query": query, "userId": user_id},
                    output={"error": "无效的用户身份"},
                    source="UNAVAILABLE",
                    error="Invalid userId for mailbox retrieval",
                ),
                "UNAVAILABLE",
            )

        accounts = context.get("userAccounts")
        if not isinstance(accounts, list) and hasattr(self.backend_tools, "list_accounts"):
            acc_res = self.backend_tools.list_accounts(uid)
            if acc_res.ok and acc_res.data:
                accounts = acc_res.data.get("records") or []
        intent = parse_search_intent(
            query,
            accounts=accounts if isinstance(accounts, list) else None,
            context=context,
        )

        search_kwargs: dict[str, Any] = {}
        if intent.account_id is not None:
            search_kwargs["account_id"] = intent.account_id
        if intent.folder:
            search_kwargs["folder"] = intent.folder
        if intent.sender:
            search_kwargs["sender"] = intent.sender
        if intent.date_from:
            search_kwargs["date_from"] = intent.date_from
        if intent.date_to:
            search_kwargs["date_to"] = intent.date_to

        result = self.backend_tools.search_mails(uid, intent.cleaned_query, limit=max(limit * 4, 20), **search_kwargs)
        if not result.ok or result.data is None:
            return (
                [],
                ToolCallRecord(
                    tool="rag_tool",
                    status="FAILED",
                    input={"query": intent.cleaned_query, "userId": uid, **search_kwargs},
                    output={"records": [], "error": result.error},
                    source="UNAVAILABLE",
                    error=result.error or "后端检索服务不可达",
                ),
                "UNAVAILABLE",
            )

        raw_records = result.data.get("records") or []
        if not raw_records and intent.cleaned_query and intent.has_filters():
            fallback_res = self.backend_tools.search_mails(uid, "", limit=max(limit * 3, 15), **search_kwargs)
            if fallback_res.ok and fallback_res.data is not None:
                raw_records = fallback_res.data.get("records") or []

        ranked, retrieval_mode = self.retriever.rank(
            intent.cleaned_query or query,
            raw_records,
            plugin_config=plugin_config,
            llm_provider=self.llm,
            top_k=limit,
        )
        return (
            ranked,
            ToolCallRecord(
                tool="rag_tool",
                status="SUCCESS",
                input={
                    "query": intent.cleaned_query,
                    "userId": uid,
                    "limit": limit,
                    **search_kwargs,
                },
                output={"records": ranked, "retrievalMode": retrieval_mode},
                source="BACKEND",
            ),
            "BACKEND",
        )


def _coerce_positive_int(value: Any, default: int) -> int:
    try:
        parsed = int(value)
    except (TypeError, ValueError):
        return default
    return parsed if parsed > 0 else default
