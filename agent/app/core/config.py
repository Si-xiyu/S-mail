import os
from dataclasses import dataclass


def _env_bool(name: str, default: str) -> bool:
    return os.getenv(name, default).strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    plugin_version: str = os.getenv("SMARTMAIL_AGENT_PLUGIN_VERSION", "0.1.0")
    backend_base_url: str = os.getenv("SMARTMAIL_BACKEND_BASE_URL", "http://localhost:8080")
    internal_token: str = os.getenv("SMARTMAIL_INTERNAL_TOKEN", "smartmail-internal-dev-token")
    plugin_token: str = os.getenv("SMARTMAIL_AGENT_PLUGIN_TOKEN", "smartmail-agent-plugin-dev-token")
    # When true, requests to /plugin/v1/* must carry a matching X-Plugin-Token header.
    require_plugin_token: bool = _env_bool("SMARTMAIL_AGENT_REQUIRE_PLUGIN_TOKEN", "true")
    mock_on_tool_error: bool = _env_bool("SMARTMAIL_AGENT_MOCK_ON_TOOL_ERROR", "false")
    timeout_seconds: float = float(os.getenv("SMARTMAIL_AGENT_TIMEOUT_SECONDS", "5"))

    # OpenAI / DeepSeek compatible chat-completions provider. Without an API key the
    # Agent runs entirely on the deterministic rule engine.
    llm_api_key: str | None = os.getenv("SMARTMAIL_LLM_API_KEY") or None
    llm_base_url: str = os.getenv("SMARTMAIL_LLM_BASE_URL", "https://api.deepseek.com/v1")
    llm_model: str = os.getenv("SMARTMAIL_LLM_MODEL", "deepseek-chat")
    llm_provider_name: str = os.getenv("SMARTMAIL_LLM_PROVIDER", "DEEPSEEK")
    llm_timeout_seconds: float = float(os.getenv("SMARTMAIL_LLM_TIMEOUT_SECONDS", "25"))
    llm_max_tokens: int = int(os.getenv("SMARTMAIL_LLM_MAX_TOKENS", "800"))


settings = Settings()
