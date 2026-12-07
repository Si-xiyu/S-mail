from __future__ import annotations

from typing import Any

from app.core.config import settings
from app.schemas.plugin import ToolCallRecord
from app.tools.backend_tools import BackendToolClient


class RagTool:
    """Retrieval boundary backed by Backend Internal Search with mock fallback."""

    def __init__(self, backend_tools: BackendToolClient | None = None) -> None:
        self.backend_tools = backend_tools or BackendToolClient()

    def search(
        self,
        user_id: int | str,
        query: str,
        context: dict[str, Any] | None = None,
    ) -> tuple[list[dict[str, Any]], ToolCallRecord, str]:
        context = context or {}
        limit = _coerce_positive_int(context.get("limit"), default=5)
        uid = _coerce_positive_int(user_id, default=0)

        if uid > 0:
            filters = {
                key: context[key] for key in ("accountId", "sender", "dateFrom", "dateTo")
                if isinstance(context.get(key), (str, int))
            }
            result = self.backend_tools.search_mails(uid, query, limit=limit, **filters)
            if result.ok and result.data is not None:
                raw_records = result.data.get("records") or []
                normalized = [
                    {
                        "mailItemId": row.get("mailItemId") or row.get("itemId"),
                        "mailId": row.get("mailId"),
                        "folder": row.get("folder"),
                        "senderEmail": row.get("senderEmail"),
                        "title": row.get("subject", ""),
                        "subject": row.get("subject", ""),
                        "snippet": row.get("snippet") or row.get("preview") or "",
                        "score": row.get("score", 1.0),
                        "source": row.get("source", "BACKEND"),
                    }
                    for row in raw_records[:limit]
                ]
                return (
                    normalized,
                    ToolCallRecord(
                        tool="rag_tool",
                        status="SUCCESS",
                        input={"query": query, "userId": uid, "limit": limit},
                        output={"records": normalized},
                        source="BACKEND",
                    ),
                    "BACKEND",
                )

        if not settings.mock_on_tool_error:
            return (
                [],
                ToolCallRecord(
                    tool="rag_tool",
                    status="FAILED",
                    input={"query": query, "limit": limit},
                    output={"records": []},
                    source="UNAVAILABLE",
                    error="Mail search unavailable",
                ),
                "UNAVAILABLE",
            )

        mock_records = [
            {
                "id": "mock-mail-001",
                "mailItemId": None,
                "mailId": None,
                "source": "MOCK",
                "title": "Project progress reminder",
                "subject": "Project progress reminder",
                "snippet": "A mock mail asks the recipient to submit project progress and prepare a short update.",
                "score": 0.72,
            },
            {
                "id": "mock-mail-002",
                "mailItemId": None,
                "mailId": None,
                "source": "MOCK",
                "title": "Security notice",
                "subject": "Security notice",
                "snippet": "A mock security notice recommends checking sender identity before opening links.",
                "score": 0.61,
            },
        ]
        selected = mock_records[:limit]
        return (
            selected,
            ToolCallRecord(
                tool="rag_tool",
                status="MOCK",
                input={"query": query, "futurePipeline": ["BM25", "VECTOR", "RRF"]},
                output={"records": selected},
                source="MOCK",
            ),
            "MOCK",
        )


def _coerce_positive_int(value: Any, default: int) -> int:
    try:
        parsed = int(value)
    except (TypeError, ValueError):
        return default
    return parsed if parsed > 0 else default
