"""OpenAI / DeepSeek compatible chat-completions provider (BYOK per-user config).

The provider depends only on ``httpx`` so the Agent keeps a tiny dependency
footprint. Every generation method returns ``None`` on failure (missing user
key, timeout, HTTP error, malformed JSON) while recording a thread-local
human-readable failure reason so callers can transparently fall back to the
deterministic rule engine and surface diagnostics to the user.
"""

from __future__ import annotations

import json
import logging
import re
import threading
import time
from dataclasses import dataclass
from typing import Any
from urllib.parse import urlparse

import httpx

from app.core.config import settings

log = logging.getLogger(__name__)

PRIORITIES = {"LOW", "NORMAL", "HIGH", "URGENT"}
RISK_LEVELS = {"LOW", "MEDIUM", "HIGH"}


@dataclass
class LlmCredentials:
    provider: str
    api_key: str
    base_url: str
    model: str


class LlmUsageCounter:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self.calls = 0
        self.failures = 0
        self.prompt_tokens = 0
        self.completion_tokens = 0
        self.total_tokens = 0

    def record(self, usage: dict[str, Any] | None) -> int:
        usage = usage or {}
        prompt = int(usage.get("prompt_tokens") or 0)
        completion = int(usage.get("completion_tokens") or 0)
        total = int(usage.get("total_tokens") or (prompt + completion))
        with self._lock:
            self.calls += 1
            self.prompt_tokens += prompt
            self.completion_tokens += completion
            self.total_tokens += total
        return total

    def record_failure(self) -> None:
        with self._lock:
            self.failures += 1

    def snapshot(self) -> dict[str, int]:
        with self._lock:
            return {
                "calls": self.calls,
                "failures": self.failures,
                "promptTokens": self.prompt_tokens,
                "completionTokens": self.completion_tokens,
                "totalTokens": self.total_tokens,
            }


class LlmProvider:
    def __init__(self) -> None:
        self.usage = LlmUsageCounter()
        self._local = threading.local()

    @property
    def last_total_tokens(self) -> int | None:
        return getattr(self._local, "last_total_tokens", None)

    @last_total_tokens.setter
    def last_total_tokens(self, value: int | None) -> None:
        self._local.last_total_tokens = value

    def get_last_error(self) -> str | None:
        return getattr(self._local, "last_error", None)

    def clear_last_error(self) -> None:
        self._local.last_error = None
        self._local.last_total_tokens = None

    def _set_last_error(self, message: str) -> None:
        self._local.last_error = message

    # ------------------------------------------------------------------ config
    def credentials(self, plugin_config: Any | None = None) -> LlmCredentials | None:
        if plugin_config is None:
            return None
        if _config_value(plugin_config, "llm_enabled", "llmEnabled") is False:
            return None

        provider = str(_config_value(plugin_config, "provider") or settings.llm_provider_name).strip() or settings.llm_provider_name
        raw_base_url = _config_value(plugin_config, "base_url", "baseUrl")
        base_url = str(raw_base_url or settings.llm_base_url).strip().rstrip("/")
        raw_model = _config_value(plugin_config, "model")
        model = str(raw_model or settings.llm_model).strip()
        raw_api_key = _config_value(plugin_config, "api_key", "apiKey")
        api_key = str(raw_api_key).strip() if raw_api_key else ""

        if not base_url.startswith(("http://", "https://")) or not model:
            return None

        if not api_key:
            if _is_local_ollama(provider, base_url):
                api_key = "ollama"
            else:
                return None

        return LlmCredentials(
            provider=provider,
            api_key=api_key,
            base_url=base_url,
            model=model,
        )

    def is_configured(self, plugin_config: Any | None = None) -> bool:
        return self.credentials(plugin_config) is not None

    # --------------------------------------------------------------- transport
    def complete(
        self,
        messages: list[dict[str, str]],
        plugin_config: Any | None = None,
        *,
        json_mode: bool = False,
        temperature: float = 0.3,
        timeout_seconds: float | None = None,
    ) -> str | None:
        self.clear_last_error()
        creds = self.credentials(plugin_config)
        if creds is None:
            self._set_last_error("未配置 API Key")
            return None
        body: dict[str, Any] = {
            "model": creds.model,
            "messages": messages,
            "temperature": temperature,
            "max_tokens": settings.llm_max_tokens,
        }
        if json_mode:
            body["response_format"] = {"type": "json_object"}
        try:
            response = httpx.post(
                f"{creds.base_url}/chat/completions",
                headers={"Authorization": f"Bearer {creds.api_key}", "Content-Type": "application/json"},
                json=body,
                timeout=timeout_seconds or settings.llm_timeout_seconds,
            )
            response.raise_for_status()
            payload = response.json()
            content = payload["choices"][0]["message"]["content"]
            self.last_total_tokens = self.usage.record(payload.get("usage"))
            text = str(content or "").strip()
            if not text:
                self.usage.record_failure()
                self._set_last_error("大模型返回内容为空")
                return None
            return text
        except Exception as exc:  # noqa: BLE001 - any failure triggers rule fallback
            self.usage.record_failure()
            reason = _format_llm_error(exc)
            self._set_last_error(reason)
            log.warning("LLM call failed (%s / %s), falling back to rules: %s", creds.provider, creds.model, reason)
            return None

    def test_connection(
        self,
        *,
        provider: str | None = None,
        base_url: str | None = None,
        model: str | None = None,
        api_key: str | None = None,
    ) -> dict[str, Any]:
        resolved_provider = (provider or "OPENAI_COMPAT").strip() or "OPENAI_COMPAT"
        resolved_url = (base_url or "").strip().rstrip("/")
        resolved_model = (model or "").strip()

        if not resolved_url.startswith(("http://", "https://")):
            return {
                "ok": False,
                "provider": resolved_provider,
                "model": resolved_model,
                "latencyMs": 0,
                "message": "Base URL 必须以 http:// 或 https:// 开头",
            }
        if not resolved_model:
            return {
                "ok": False,
                "provider": resolved_provider,
                "model": "",
                "latencyMs": 0,
                "message": "请填写模型名称（Model）",
            }

        creds = self.credentials(
            {
                "llmEnabled": True,
                "provider": resolved_provider,
                "baseUrl": resolved_url,
                "model": resolved_model,
                "apiKey": api_key,
            }
        )
        if creds is None:
            return {
                "ok": False,
                "provider": resolved_provider,
                "model": resolved_model,
                "latencyMs": 0,
                "message": "请填写 API Key",
            }

        started = time.perf_counter()
        try:
            response = httpx.post(
                f"{creds.base_url}/chat/completions",
                headers={"Authorization": f"Bearer {creds.api_key}", "Content-Type": "application/json"},
                json={
                    "model": creds.model,
                    "messages": [{"role": "user", "content": "Reply with OK"}],
                    "max_tokens": 8,
                    "temperature": 0,
                },
                timeout=min(15.0, settings.llm_timeout_seconds),
            )
            response.raise_for_status()
            payload = response.json()
            _ = payload["choices"][0]["message"]["content"]
            latency_ms = max(1, int((time.perf_counter() - started) * 1000))
            return {
                "ok": True,
                "provider": creds.provider,
                "model": creds.model,
                "latencyMs": latency_ms,
                "message": f"连接成功（耗时 {latency_ms} ms）",
            }
        except Exception as exc:  # noqa: BLE001
            self.usage.record_failure()
            latency_ms = max(0, int((time.perf_counter() - started) * 1000))
            return {
                "ok": False,
                "provider": creds.provider,
                "model": creds.model,
                "latencyMs": latency_ms,
                "message": _format_llm_error(exc),
            }

    # ------------------------------------------------------------ capabilities
    def analyze_mail(
        self,
        *,
        subject: str,
        content: str,
        sender: str,
        categories: list[str],
        plugin_config: Any | None = None,
    ) -> dict[str, Any] | None:
        prompt = (
            "你是邮件分析助手。请阅读邮件并只输出一个 JSON 对象，字段如下：\n"
            '{"summary": ["不超过3条，每条不超过60字的要点"], '
            '"category": "必须从候选分类中选择一个", '
            '"junk": true或false, '
            '"priority": "LOW|NORMAL|HIGH|URGENT", '
            '"priorityScore": 0到100的整数, '
            '"riskLevel": "LOW|MEDIUM|HIGH", '
            '"riskHints": ["安全风险提示，没有则为空数组"]}\n'
            f"候选分类：{', '.join(categories) or 'Other'}\n"
            "摘要使用与邮件相同的语言。\n\n"
            f"发件人：{sender}\n主题：{subject}\n正文：\n{_clip(content, 4000)}"
        )
        raw = self.complete(
            [
                {"role": "system", "content": "You are a precise email triage assistant. Reply with JSON only."},
                {"role": "user", "content": prompt},
            ],
            plugin_config,
            json_mode=True,
            temperature=0.1,
        )
        if raw is None:
            return None
        data = _parse_json_object(raw)
        if data is None:
            self.usage.record_failure()
            self._set_last_error("模型返回格式非有效 JSON")
            return None
        summary = [str(item).strip() for item in (data.get("summary") or []) if str(item).strip()][:3]
        priority = str(data.get("priority") or "NORMAL").upper()
        risk_level = str(data.get("riskLevel") or "LOW").upper()
        try:
            score = max(0, min(100, int(data.get("priorityScore", 50))))
        except (TypeError, ValueError):
            score = 50
        if not summary or priority not in PRIORITIES or risk_level not in RISK_LEVELS:
            self.usage.record_failure()
            self._set_last_error("模型返回的 JSON 字段不符合要求")
            return None
        return {
            "summary": summary,
            "category": str(data.get("category") or "").strip(),
            "junk": bool(data.get("junk", False)),
            "priority": priority,
            "priorityScore": score,
            "riskLevel": risk_level,
            "riskHints": [str(item).strip() for item in (data.get("riskHints") or []) if str(item).strip()][:5],
        }

    def draft_reply(self, *, subject: str, content: str, sender: str, plugin_config: Any | None = None) -> str | None:
        return self.complete(
            [
                {
                    "role": "system",
                    "content": "你是专业的邮件写作助手。根据来信撰写一封得体、简洁、可直接发送的回复正文，"
                    "使用与来信相同的语言，不要输出主题行，不要编造来信中没有的事实。",
                },
                {"role": "user", "content": f"发件人：{sender}\n主题：{subject}\n来信正文：\n{_clip(content, 4000)}"},
            ],
            plugin_config,
            temperature=0.5,
        )

    def answer(self, *, system: str, question: str, context: str, plugin_config: Any | None = None) -> str | None:
        return self.complete(
            [
                {"role": "system", "content": system},
                {"role": "user", "content": f"参考资料：\n{_clip(context, 6000)}\n\n用户问题：{question}"},
            ],
            plugin_config,
        )

    def embed_texts(
        self,
        texts: list[str],
        plugin_config: Any | None = None,
        *,
        timeout_seconds: float | None = None,
    ) -> list[list[float]] | None:
        if not texts:
            return None
        emb_model = _config_value(plugin_config, "embedding_model", "embeddingModel")
        if not emb_model or not str(emb_model).strip():
            return None
        creds = self.credentials(plugin_config)
        if creds is None:
            return None
        try:
            response = httpx.post(
                f"{creds.base_url}/embeddings",
                headers={"Authorization": f"Bearer {creds.api_key}", "Content-Type": "application/json"},
                json={"model": str(emb_model).strip(), "input": texts},
                timeout=timeout_seconds or min(12.0, settings.llm_timeout_seconds),
            )
            response.raise_for_status()
            rows = sorted(response.json().get("data") or [], key=lambda r: int(r.get("index", 0)))
            vectors = [row["embedding"] for row in rows if isinstance(row.get("embedding"), list)]
            return vectors if len(vectors) == len(texts) else None
        except Exception:  # noqa: BLE001 - embedding fallback to local sparse cosine
            return None


def _is_local_ollama(provider: str, base_url: str) -> bool:
    if provider.upper() == "OLLAMA":
        return True
    parsed = urlparse(base_url)
    return parsed.hostname in {"localhost", "127.0.0.1"}


def _format_llm_error(exc: Exception) -> str:
    if isinstance(exc, (httpx.TimeoutException, TimeoutError)):
        return "请求超时，请检查网络或 Base URL"
    if isinstance(exc, httpx.HTTPStatusError):
        code = exc.response.status_code
        detail = _extract_http_error_detail(exc.response)
        if code in (401, 403):
            return f"API Key 无效或无权限（HTTP {code}）"
        if code == 404:
            return "接口路径或模型不存在（HTTP 404），请检查 Base URL 与 Model"
        if code == 429:
            return "API 配额不足或请求过于频繁（HTTP 429）"
        return f"大模型接口返回 HTTP {code}" + (f": {detail}" if detail else "")
    if isinstance(exc, (httpx.ConnectError, OSError)):
        return "无法连接到大模型接口，请检查 Base URL"
    return f"大模型调用失败: {str(exc)[:100]}"


def _extract_http_error_detail(response: httpx.Response) -> str:
    try:
        data = response.json()
        if isinstance(data, dict):
            err = data.get("error")
            if isinstance(err, dict) and err.get("message"):
                return str(err["message"])[:120]
            if data.get("message"):
                return str(data["message"])[:120]
    except Exception:  # noqa: BLE001
        pass
    return ""


def _config_value(config: Any | None, *names: str) -> Any:
    if config is None:
        return None
    for name in names:
        if isinstance(config, dict):
            if name in config:
                return config[name]
        elif hasattr(config, name):
            value = getattr(config, name)
            if value is not None:
                return value
    return None


def _clip(text: str, limit: int) -> str:
    text = text or ""
    return text if len(text) <= limit else text[:limit] + "..."


def _parse_json_object(raw: str) -> dict[str, Any] | None:
    text = raw.strip()
    fenced = re.search(r"```(?:json)?\s*(\{.*\})\s*```", text, re.DOTALL)
    if fenced:
        text = fenced.group(1)
    elif not text.startswith("{"):
        start, end = text.find("{"), text.rfind("}")
        if start < 0 or end <= start:
            return None
        text = text[start : end + 1]
    try:
        data = json.loads(text)
    except json.JSONDecodeError:
        return None
    return data if isinstance(data, dict) else None


llm_provider = LlmProvider()
