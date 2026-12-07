from __future__ import annotations

import unittest
from datetime import date
from unittest.mock import Mock, patch

from app.llm.provider import LlmProvider
from app.schemas.agent import ToolResult
from app.schemas.plugin import PluginChatRequest
from app.services.hybrid_retriever import HybridRetriever, chunk_email, parse_search_intent
from app.services.rag_tool import RagTool
from app.services.tool_router import ToolRouter


class HybridRagTests(unittest.TestCase):
    def test_parse_search_intent_extracts_account_folder_sender_and_dates(self) -> None:
        accounts = [
            {"accountId": 1, "emailAddress": "demo@smartmail.local", "displayName": "主邮箱", "providerType": "SMARTMAIL"},
            {"accountId": 5, "emailAddress": "tester@qq.com", "displayName": "QQ 邮箱", "providerType": "IMAP_SMTP"},
        ]
        intent = parse_search_intent(
            "帮我查一下最近7天QQ邮箱已发送里来自 boss@company.com 关于项目验收的邮件",
            accounts=accounts,
            today=date(2026, 12, 7),
        )
        self.assertEqual(intent.account_id, 5)
        self.assertEqual(intent.folder, "SENT")
        self.assertEqual(intent.sender, "boss@company.com")
        self.assertEqual(intent.date_from, "2026-12-01")
        self.assertEqual(intent.date_to, "2026-12-07")
        self.assertIn("项目验收", intent.cleaned_query)

    def test_chunking_and_rrf_rank_prefers_relevant_email_with_or_without_embeddings(self) -> None:
        long_body = ("无关内容占位。" * 35) + "课程项目最终验收与答辩安排于周五14点进行，请提前上传PPT。"
        records = [
            {
                "mailItemId": 11,
                "mailId": 110,
                "accountId": 1,
                "accountEmail": "demo@smartmail.local",
                "providerType": "SMARTMAIL",
                "folder": "INBOX",
                "senderEmail": "news@example.com",
                "subject": "每周技术资讯精选",
                "contentExcerpt": "本期分享前端工程化实践和CSS动画技巧。",
            },
            {
                "mailItemId": 22,
                "mailId": 220,
                "accountId": 5,
                "accountEmail": "tester@qq.com",
                "providerType": "IMAP_SMTP",
                "folder": "INBOX",
                "senderEmail": "teacher@qq.com",
                "subject": "课程项目答辩与验收通知",
                "contentExcerpt": long_body,
            },
        ]
        chunks = chunk_email(records[1], chunk_size=120, overlap=20)
        self.assertGreaterEqual(len(chunks), 2)

        retriever = HybridRetriever()
        ranked, mode = retriever.rank("课程项目答辩验收", records, top_k=5)
        self.assertEqual(mode, "HYBRID_RRF_LOCAL")
        self.assertEqual(ranked[0]["mailItemId"], 22)
        self.assertEqual(ranked[0]["accountEmail"], "tester@qq.com")

        # When embedding_model is configured and embed_texts returns vectors (query + 2 email chunks), uses HYBRID_RRF_EMBEDDING
        llm = LlmProvider()
        with patch.object(llm, "embed_texts", return_value=[[1.0, 0.0], [0.1, 0.9], [0.98, 0.02]]):
            emb_ranked, emb_mode = retriever.rank(
                "答辩安排",
                records,
                plugin_config={"embeddingModel": "text-embedding-3-small"},
                llm_provider=llm,
                top_k=5,
            )
        self.assertEqual(emb_mode, "HYBRID_RRF_EMBEDDING")
        self.assertEqual(emb_ranked[0]["mailItemId"], 22)

    def test_rag_tool_metadata_fallback_and_no_mock_when_backend_down(self) -> None:
        backend_tools = Mock()
        backend_tools.list_accounts.return_value = ToolResult(
            ok=True,
            data={"records": [{"accountId": 5, "emailAddress": "tester@qq.com", "providerType": "IMAP_SMTP"}]},
        )
        backend_tools.search_mails.side_effect = [
            ToolResult(ok=True, data={"records": []}),
            ToolResult(
                ok=True,
                data={
                    "records": [
                        {
                            "mailItemId": 77,
                            "mailId": 770,
                            "accountId": 5,
                            "accountEmail": "tester@qq.com",
                            "providerType": "IMAP_SMTP",
                            "folder": "INBOX",
                            "senderEmail": "partner@qq.com",
                            "subject": "QQ 邮件测试回执",
                            "snippet": "这是一封真实 QQ 邮箱邮件",
                            "score": 1.0,
                        }
                    ]
                },
            ),
        ]
        rag = RagTool(backend_tools)
        records, tc, source = rag.search(1, "最近QQ邮箱有哪些重要通知？")
        self.assertEqual(source, "BACKEND")
        self.assertEqual(tc.status, "SUCCESS")
        self.assertEqual(len(records), 1)
        self.assertEqual(records[0]["accountEmail"], "tester@qq.com")

        # Offline -> UNAVAILABLE, never mock-mail-001
        backend_tools.search_mails.side_effect = None
        backend_tools.search_mails.return_value = ToolResult(ok=False, error="connection refused")
        router = ToolRouter(backend_tools=backend_tools)
        resp = router.chat(PluginChatRequest(sessionId="s1", userId=1, scope="GLOBAL", message="找一下通知"))
        self.assertEqual(resp.status, "PARTIAL")
        self.assertEqual(resp.tool_calls[0].source, "UNAVAILABLE")
        self.assertNotIn("mock", resp.answer.lower())


if __name__ == "__main__":
    unittest.main()
