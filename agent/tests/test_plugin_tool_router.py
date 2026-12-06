from __future__ import annotations

import unittest
from unittest.mock import Mock, patch

from app.schemas.agent import ToolResult
from app.schemas.plugin import PluginChatRequest
from app.services.tool_router import ToolRouter
from app.tools.backend_tools import BackendToolClient, to_mail_context


class ToolRouterTest(unittest.TestCase):
    def setUp(self) -> None:
        self.router = ToolRouter()

    def test_disabled_plugin_returns_disabled(self) -> None:
        response = self.router.chat(
            PluginChatRequest(
                sessionId="s1",
                userId=1,
                scope="CURRENT_MAIL",
                message="这封邮件需要我做什么？",
                pluginConfig={"aiPluginEnabled": False},
            )
        )

        self.assertEqual(response.status, "DISABLED")
        self.assertIn("disabled", response.answer.lower())
        self.assertEqual(response.tool_calls, [])
        self.assertEqual(response.pending_actions, [])

    def test_global_uses_backend_search_and_falls_back_to_mock(self) -> None:
        with patch.object(
            self.router.backend_tools,
            "search_mails",
            return_value=ToolResult(
                ok=True,
                data={
                    "records": [
                        {
                            "mailItemId": 88,
                            "mailId": 77,
                            "folder": "INBOX",
                            "senderEmail": "teacher@smartmail.local",
                            "subject": "项目进度提醒",
                            "snippet": "请提交本周项目进度",
                            "score": 1.0,
                            "source": "BACKEND",
                        }
                    ]
                },
            ),
        ):
            backend_resp = self.router.chat(
                PluginChatRequest(
                    sessionId="s1",
                    userId=1,
                    scope="GLOBAL",
                    message="最近有哪些项目进度邮件？",
                )
            )
        self.assertEqual(backend_resp.status, "SUCCEEDED")
        self.assertIn("项目进度提醒", backend_resp.answer)
        self.assertEqual(backend_resp.tool_calls[0].source, "BACKEND")

        with patch.object(self.router.backend_tools, "search_mails", return_value=ToolResult(ok=False, error="down")):
            response = self.router.chat(
                PluginChatRequest(
                    sessionId="s1",
                    userId=1,
                    scope="GLOBAL",
                    message="最近有哪些项目进度邮件？",
                )
            )

        self.assertEqual(response.status, "SUCCEEDED")
        self.assertIn("mock retrieval", response.answer)
        self.assertEqual(response.tool_calls[0].tool, "rag_tool")
        self.assertEqual(response.tool_calls[0].source, "MOCK")
        self.assertEqual(response.tool_calls[0].output["records"][0]["source"], "MOCK")

    def test_global_reply_only_keeps_citations_from_retrieved_mail(self) -> None:
        with (
            patch.object(self.router.backend_tools, "search_mails", return_value=ToolResult(
                ok=True, data={"records": [{"mailItemId": 88, "subject": "项目", "snippet": "周一提交"}]}
            )),
            patch.object(self.router.llm, "credentials", return_value=Mock(provider="OPENAI", model="test-model")),
            patch.object(self.router.llm, "answer", return_value="周一提交 [[mail:88]] [[mail:999]]"),
        ):
            response = self.router.chat(PluginChatRequest(
                sessionId="s1", userId=1, scope="GLOBAL", message="什么时候提交项目？"
            ))
        self.assertIn("[[mail:88]]", response.answer)
        self.assertNotIn("[[mail:999]]", response.answer)
        self.assertEqual(response.mode, "llm")

    def test_current_mail_write_request_becomes_pending_action(self) -> None:
        response = self.router.chat(
            PluginChatRequest(
                sessionId="s1",
                userId=1,
                scope="CURRENT_MAIL",
                message="把这封邮件标为已读",
                context={"mailId": 42},
                toolPolicy={"agentAutoWriteEnabled": False},
            )
        )

        self.assertEqual(response.status, "SUCCEEDED")
        self.assertEqual(response.pending_actions[0].type, "MARK_READ")
        self.assertEqual(response.pending_actions[0].action_id, "s1:42:MARK_READ")
        self.assertEqual(response.pending_actions[0].label, "标记为已读")
        self.assertEqual(response.pending_actions[0].status, "PENDING")
        self.assertEqual(response.pending_actions[0].payload["mailItemId"], 42)

    def test_set_category_resolves_id_from_user_categories_in_context(self) -> None:
        response = self.router.chat(
            PluginChatRequest(
                sessionId="s1",
                userId=1,
                scope="CURRENT_MAIL",
                message="请把这封邮件分类到课程",
                context={
                    "mailItemId": 88,
                    "userCategories": [{"id": 1, "name": "课程"}, {"id": 2, "name": "项目"}],
                },
                toolPolicy={"agentAutoWriteEnabled": False},
            )
        )
        self.assertEqual(response.status, "SUCCEEDED")
        self.assertEqual(response.pending_actions[0].type, "SET_CATEGORY")
        self.assertEqual(response.pending_actions[0].payload["categoryId"], 1)

    def test_auto_write_keeps_pending_backend_required_action(self) -> None:
        response = self.router.chat(
            PluginChatRequest(
                sessionId="s1",
                userId=1,
                scope="CURRENT_MAIL",
                message="设置为高优先级",
                context={"mailId": 7},
                toolPolicy={"agentAutoWriteEnabled": True},
            )
        )

        self.assertEqual(response.status, "SUCCEEDED")
        self.assertEqual(response.pending_actions[0].type, "SET_PRIORITY")
        self.assertEqual(response.pending_actions[0].status, "PENDING")
        self.assertEqual(response.pending_actions[0].execution, "BACKEND_REQUIRED")
        self.assertEqual(response.pending_actions[0].payload["mailItemId"], 7)

    def test_write_request_without_mail_item_context_is_rejected_before_backend_delegation(self) -> None:
        response = self.router.chat(
            PluginChatRequest(
                sessionId="s1",
                userId=1,
                scope="CURRENT_MAIL",
                message="Set priority to high",
                context={},
                toolPolicy={"agentAutoWriteEnabled": False},
            )
        )

        self.assertEqual(response.status, "FAILED")
        self.assertEqual(response.pending_actions, [])

    def test_set_category_action_payload_uses_backend_category_id_contract(self) -> None:
        response = self.router.chat(
            PluginChatRequest(
                sessionId="s1",
                userId=1,
                scope="CURRENT_MAIL",
                message="Set category",
                context={"mailItemId": 7, "categoryId": 12},
                toolPolicy={"agentAutoWriteEnabled": False},
            )
        )

        self.assertEqual(response.status, "SUCCEEDED")
        self.assertEqual(response.pending_actions[0].type, "SET_CATEGORY")
        self.assertEqual(response.pending_actions[0].payload["categoryId"], 12)
        self.assertNotIn("category", response.pending_actions[0].payload)


class BackendToolClientTest(unittest.TestCase):
    def setUp(self) -> None:
        self.client = BackendToolClient()

    def test_current_mail_context_prefers_mail_item_context_path(self) -> None:
        response = Mock()
        response.raise_for_status.return_value = None
        response.json.return_value = {
            "data": {
                "mailItemId": 88,
                "userId": 1,
                "senderEmail": "teacher@example.com",
                "subject": "Project update",
                "contentText": "Please send the project update.",
            }
        }

        with patch("app.tools.backend_tools.httpx.get", return_value=response) as get:
            result = self.client.get_current_mail_context({"mailItemId": 88}, 1)

        self.assertTrue(result.ok)
        self.assertEqual(result.data["source"], "BACKEND")
        self.assertTrue(get.call_args.args[0].endswith("/internal/v1/tools/mail-items/88/context"))
        self.assertEqual(get.call_args.kwargs["params"], {"userId": 1})
        self.assertEqual(to_mail_context(result.data).mail_id, 88)

    def test_mail_item_id_does_not_fallback_to_get_mail_with_item_id(self) -> None:
        with patch("app.tools.backend_tools.httpx.get", side_effect=Exception("not found")) as get:
            result = self.client.get_current_mail_context({"mailItemId": 88}, 1)

        self.assertFalse(result.ok)
        self.assertEqual(get.call_count, 1)
        self.assertTrue(get.call_args.args[0].endswith("/internal/v1/tools/mail-items/88/context"))

    def test_current_mail_context_falls_back_to_legacy_mail_path(self) -> None:
        legacy_response = Mock()
        legacy_response.raise_for_status.return_value = None
        legacy_response.json.return_value = {
            "data": {
                "mailId": 42,
                "userId": 1,
                "senderEmail": "teacher@example.com",
                "subject": "Legacy mail",
                "contentText": "Legacy context response.",
            }
        }

        with patch("app.tools.backend_tools.httpx.get", side_effect=[Exception("new path unavailable"), legacy_response]) as get:
            result = self.client.get_current_mail_context({"mailId": 42}, 1)

        self.assertTrue(result.ok)
        self.assertEqual(result.data["source"], "BACKEND")
        self.assertTrue(get.call_args_list[0].args[0].endswith("/internal/v1/tools/mail-items/42/context"))
        self.assertTrue(get.call_args_list[1].args[0].endswith("/internal/v1/tools/mails/42"))
        self.assertEqual(get.call_args_list[1].kwargs["params"], {"userId": 1})


if __name__ == "__main__":
    unittest.main()
