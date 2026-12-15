from __future__ import annotations

import json
import unittest
from unittest.mock import Mock, patch

import httpx

from app.core.config import Settings
from app.llm.provider import LlmProvider
from app.schemas.agent import AnalysisRequest
from app.services.analysis_provider import RulesAnalysisProvider


class LlmProviderTests(unittest.TestCase):
    def test_credentials_do_not_fallback_to_server_env_key(self) -> None:
        provider = LlmProvider()
        with patch("app.llm.provider.settings", Settings(llm_api_key="sk-server-should-not-be-used")):
            self.assertIsNone(provider.credentials({"aiPluginEnabled": True, "llmEnabled": True}))
            self.assertIsNone(provider.credentials(None))

    def test_local_ollama_works_without_api_key(self) -> None:
        provider = LlmProvider()
        creds = provider.credentials(
            {
                "aiPluginEnabled": True,
                "llmEnabled": True,
                "provider": "OLLAMA",
                "baseUrl": "http://127.0.0.1:11434/v1/",
                "model": "qwen2.5:7b",
            }
        )
        self.assertIsNotNone(creds)
        assert creds is not None
        self.assertEqual(creds.provider, "OLLAMA")
        self.assertEqual(creds.base_url, "http://127.0.0.1:11434/v1")
        self.assertEqual(creds.model, "qwen2.5:7b")
        self.assertEqual(creds.api_key, "ollama")

    def test_analyze_mail_uses_llm_and_records_token_usage(self) -> None:
        provider = LlmProvider()
        mock_response = Mock()
        mock_response.raise_for_status.return_value = None
        mock_response.json.return_value = {
            "choices": [
                {
                    "message": {
                        "content": json.dumps(
                            {
                                "summary": ["请于明天前提交系统架构报告。"],
                                "category": "课程",
                                "junk": False,
                                "priority": "HIGH",
                                "priorityScore": 85,
                                "riskLevel": "LOW",
                                "riskHints": [],
                            },
                            ensure_ascii=False,
                        )
                    }
                }
            ],
            "usage": {"prompt_tokens": 120, "completion_tokens": 45, "total_tokens": 165},
        }
        analysis_provider = RulesAnalysisProvider(llm=provider)
        req = AnalysisRequest(
            taskId=101,
            userId=1,
            mailItemId=12,
            mail={"subject": "课程报告", "contentText": "请明天前提交系统架构报告。", "senderEmail": "teacher@smartmail.local"},
            userCategories=[{"id": 5, "name": "课程"}, {"id": 6, "name": "Other"}],
            pluginConfig={
                "aiPluginEnabled": True,
                "llmEnabled": True,
                "provider": "DEEPSEEK",
                "apiKey": "sk-test",
                "model": "deepseek-chat",
            },
        )

        with patch("app.llm.provider.httpx.post", return_value=mock_response) as post_mock:
            result = analysis_provider.analyze(req)

        self.assertEqual(post_mock.call_count, 1)
        self.assertEqual(result.status, "SUCCEEDED")
        self.assertEqual(result.category.id, 5)
        self.assertEqual(result.category.name, "课程")
        self.assertEqual(result.priority, "HIGH")
        self.assertEqual(result.model_info.mode, "llm")
        self.assertEqual(result.model_info.provider, "DEEPSEEK")
        self.assertFalse(result.model_info.fallback_used)
        self.assertIsNone(result.model_info.fallback_reason)
        self.assertEqual(result.model_info.total_tokens, 165)
        self.assertEqual(provider.usage.snapshot()["totalTokens"], 165)

    def test_analyze_mail_falls_back_to_rules_with_reason_on_timeout_and_401(self) -> None:
        provider = LlmProvider()
        analysis_provider = RulesAnalysisProvider(llm=provider)
        req = AnalysisRequest(
            taskId=102,
            userId=1,
            mailItemId=13,
            mail={"subject": "紧急会议通知", "contentText": "明天上午十点开项目评审会议。", "senderEmail": "pm@smartmail.local"},
            userCategories=[{"id": 7, "name": "会议"}, {"id": 8, "name": "Other"}],
            pluginConfig={"aiPluginEnabled": True, "llmEnabled": True, "apiKey": "sk-test"},
        )

        with patch("app.llm.provider.httpx.post", side_effect=TimeoutError("timeout")):
            result = analysis_provider.analyze(req)

        self.assertEqual(result.status, "SUCCEEDED")
        self.assertTrue(result.model_info.fallback_used)
        self.assertEqual(result.model_info.mode, "rules-fallback")
        self.assertIn("超时", result.model_info.fallback_reason or "")
        self.assertEqual(result.category.id, 7)

        resp_401 = httpx.Response(401, request=httpx.Request("POST", "https://api.deepseek.com/v1/chat/completions"))
        with patch(
            "app.llm.provider.httpx.post",
            side_effect=httpx.HTTPStatusError("unauthorized", request=resp_401.request, response=resp_401),
        ):
            result_401 = analysis_provider.analyze(req)

        self.assertEqual(result_401.model_info.mode, "rules-fallback")
        self.assertIn("401", result_401.model_info.fallback_reason or "")

    def test_connection_probe_success_and_missing_key(self) -> None:
        provider = LlmProvider()
        missing = provider.test_connection(
            provider="DEEPSEEK",
            base_url="https://api.deepseek.com/v1",
            model="deepseek-chat",
            api_key="",
        )
        self.assertFalse(missing["ok"])
        self.assertIn("API Key", missing["message"])

        mock_ok = Mock()
        mock_ok.raise_for_status.return_value = None
        mock_ok.json.return_value = {"choices": [{"message": {"content": "OK"}}]}
        with patch("app.llm.provider.httpx.post", return_value=mock_ok):
            ok_res = provider.test_connection(
                provider="DEEPSEEK",
                base_url="https://api.deepseek.com/v1",
                model="deepseek-chat",
                api_key="sk-user-key",
            )
        self.assertTrue(ok_res["ok"])
        self.assertEqual(ok_res["provider"], "DEEPSEEK")
        self.assertGreaterEqual(ok_res["latencyMs"], 1)


if __name__ == "__main__":
    unittest.main()
