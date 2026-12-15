from __future__ import annotations

import json
import unittest
from unittest.mock import Mock, patch

from fastapi.testclient import TestClient

from app.core.config import settings
from app.main import app

PLUGIN_HEADERS = {"X-Plugin-Token": settings.plugin_token}
LLM_CONFIG = {
    "aiPluginEnabled": True,
    "llmEnabled": True,
    "provider": "DEEPSEEK",
    "baseUrl": "https://api.deepseek.com/v1",
    "model": "deepseek-chat",
    "apiKey": "sk-test-writing",
}


class WritingAndBriefingTests(unittest.TestCase):
    def setUp(self) -> None:
        self.client = TestClient(app)

    def test_writing_endpoints_require_plugin_token(self) -> None:
        resp = self.client.post("/plugin/v1/writing/compose", json={"intent": "请假一天"})
        self.assertEqual(resp.status_code, 403)

    def test_compose_uses_llm_and_falls_back_cleanly(self) -> None:
        mock_ok = Mock()
        mock_ok.raise_for_status.return_value = None
        mock_ok.json.return_value = {
            "choices": [{"message": {"content": json.dumps({"subject": "项目周报提交", "content": "老师您好，本周进度已整理完毕。"})}}],
            "usage": {"prompt_tokens": 50, "completion_tokens": 30, "total_tokens": 80},
        }
        with patch("app.llm.provider.httpx.post", return_value=mock_ok):
            res = self.client.post(
                "/plugin/v1/writing/compose",
                headers=PLUGIN_HEADERS,
                json={"intent": "提交本周项目周报", "tone": "FORMAL", "language": "ZH", "pluginConfig": LLM_CONFIG},
            )
        self.assertEqual(res.status_code, 200)
        body = res.json()
        self.assertEqual(body["mode"], "llm")
        self.assertEqual(body["subject"], "项目周报提交")

        fallback = self.client.post(
            "/plugin/v1/writing/compose",
            headers=PLUGIN_HEADERS,
            json={"intent": "提交周报", "tone": "FORMAL", "language": "ZH", "pluginConfig": {"aiPluginEnabled": True}},
        )
        self.assertEqual(fallback.status_code, 200)
        self.assertEqual(fallback.json()["mode"], "rules-fallback")
        self.assertIn("未配置", fallback.json()["fallbackReason"])

    def test_rewrite_supports_actions_and_fallback(self) -> None:
        mock_ok = Mock()
        mock_ok.raise_for_status.return_value = None
        mock_ok.json.return_value = {
            "choices": [{"message": {"content": "Dear Professor, I would like to submit my report tomorrow."}}],
        }
        with patch("app.llm.provider.httpx.post", return_value=mock_ok):
            res = self.client.post(
                "/plugin/v1/writing/rewrite",
                headers=PLUGIN_HEADERS,
                json={"content": "明天交报告", "action": "TRANSLATE_EN", "pluginConfig": LLM_CONFIG},
            )
        self.assertEqual(res.status_code, 200)
        self.assertEqual(res.json()["mode"], "llm")
        self.assertIn("Professor", res.json()["content"])

    def test_pre_send_check_detects_missing_attachment_and_respects_clean_llm(self) -> None:
        # Missing attachment deterministic rule when no API key is configured
        rule_res = self.client.post(
            "/plugin/v1/writing/pre-send-check",
            headers=PLUGIN_HEADERS,
            json={
                "subject": "项目报告",
                "content": "请查收附件中的项目设计文档。",
                "recipients": ["teacher@smartmail.local"],
                "attachmentCount": 0,
                "pluginConfig": {"aiPluginEnabled": True},
            },
        )
        self.assertEqual(rule_res.status_code, 200)
        rule_body = rule_res.json()
        self.assertTrue(rule_body["needsAttention"])
        self.assertEqual(rule_body["issues"][0]["type"], "MISSING_ATTACHMENT")

        # Clean mail with LLM configured -> needsAttention=False
        mock_clean = Mock()
        mock_clean.raise_for_status.return_value = None
        mock_clean.json.return_value = {
            "choices": [{"message": {"content": json.dumps({"needsAttention": False, "issues": []})}}],
        }
        with patch("app.llm.provider.httpx.post", return_value=mock_clean):
            clean_res = self.client.post(
                "/plugin/v1/writing/pre-send-check",
                headers=PLUGIN_HEADERS,
                json={
                    "subject": "会议时间确认",
                    "content": "张老师您好，明天下午三点我们在教学楼201准时参会。",
                    "recipients": ["teacher@smartmail.local"],
                    "attachmentCount": 0,
                    "pluginConfig": LLM_CONFIG,
                },
            )
        self.assertEqual(clean_res.status_code, 200)
        self.assertFalse(clean_res.json()["needsAttention"])
        self.assertEqual(clean_res.json()["issues"], [])

        # Timeout fallback does not block send when mail has no rule issues
        with patch("app.llm.provider.httpx.post", side_effect=TimeoutError("timeout")):
            timeout_res = self.client.post(
                "/plugin/v1/writing/pre-send-check",
                headers=PLUGIN_HEADERS,
                json={
                    "subject": "进度同步",
                    "content": "已完成接口联调。",
                    "recipients": ["alice@smartmail.local"],
                    "attachmentCount": 0,
                    "pluginConfig": LLM_CONFIG,
                },
            )
        self.assertEqual(timeout_res.status_code, 200)
        self.assertFalse(timeout_res.json()["needsAttention"])

    def test_daily_briefing_links_valid_mail_item_ids(self) -> None:
        mock_brief = Mock()
        mock_brief.raise_for_status.return_value = None
        mock_brief.json.return_value = {
            "choices": [
                {
                    "message": {
                        "content": json.dumps(
                            {
                                "overview": "今日共有1封未读紧急课程邮件需要今天处理。",
                                "highlights": ["张教授要求今晚提交架构设计终稿"],
                                "todos": [
                                    {
                                        "title": "提交软件体系结构终稿",
                                        "deadline": "今晚 22:00",
                                        "priority": "URGENT",
                                        "mailItemId": 42,
                                    }
                                ],
                            }
                        )
                    }
                }
            ]
        }
        with patch("app.llm.provider.httpx.post", return_value=mock_brief):
            res = self.client.post(
                "/plugin/v1/briefing/daily",
                headers=PLUGIN_HEADERS,
                json={
                    "mails": [
                        {
                            "mailItemId": 42,
                            "subject": "架构设计终稿提醒",
                            "senderEmail": "teacher@smartmail.local",
                            "read": False,
                            "priority": "URGENT",
                            "snippet": "请于今晚 22:00 前提交终稿",
                            "summary": ["今晚22:00前提交架构设计终稿"],
                        }
                    ],
                    "pluginConfig": LLM_CONFIG,
                },
            )
        self.assertEqual(res.status_code, 200)
        body = res.json()
        self.assertEqual(body["mode"], "llm")
        self.assertEqual(body["unreadCount"], 1)
        self.assertEqual(body["todos"][0]["mailItemId"], 42)
        self.assertEqual(body["todos"][0]["subject"], "架构设计终稿提醒")


if __name__ == "__main__":
    unittest.main()
