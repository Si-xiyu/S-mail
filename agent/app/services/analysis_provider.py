from __future__ import annotations

from app.llm.provider import LlmProvider, llm_provider
from app.schemas.agent import AnalysisCategory, AnalysisRequest, AnalysisResponse, ModelInfo
from app.services.rule_engine import RuleEngine


class RulesAnalysisProvider:
    """Automatic mail analysis: user-configured LLM first, deterministic rules as fallback."""

    def __init__(self, rule_engine: RuleEngine | None = None, llm: LlmProvider | None = None) -> None:
        self.rule_engine = rule_engine or RuleEngine()
        self.llm = llm or llm_provider

    def analyze(self, request: AnalysisRequest) -> AnalysisResponse:
        llm_response = self._analyze_with_llm(request)
        if llm_response is not None:
            return llm_response
        return self.rule_engine.analysis_response(
            subject=request.mail.subject,
            content=request.mail.body_text(),
            sender=request.mail.sender_text(),
            user_categories=request.user_categories,
            behavior_signals=request.behavior_signals,
            model_info=self.model_info(request),
        )

    def _analyze_with_llm(self, request: AnalysisRequest) -> AnalysisResponse | None:
        creds = self.llm.credentials(request.plugin_config)
        if creds is None:
            return None
        categories = self.rule_engine.category_options(request.user_categories)
        result = self.llm.analyze_mail(
            subject=request.mail.subject,
            content=request.mail.body_text(),
            sender=request.mail.sender_text(),
            categories=[category.name for category in categories],
            plugin_config=request.plugin_config,
        )
        if result is None:
            return None
        category = self._resolve_category(result["category"], categories, result["junk"], request)
        return AnalysisResponse(
            status="SUCCEEDED",
            summary=result["summary"],
            category=category,
            junk=result["junk"],
            priority=result["priority"],
            priorityScore=result["priorityScore"],
            riskLevel=result["riskLevel"],
            riskHints=result["riskHints"],
            modelInfo=ModelInfo(
                provider=creds.provider,
                model=creds.model,
                mode="llm",
                llmEnabled=True,
                ragTool="BACKEND_SEARCH",
                fallbackUsed=False,
                fallbackReason=None,
                totalTokens=self.llm.last_total_tokens,
            ),
        )

    def _resolve_category(
        self,
        name: str,
        categories: list[AnalysisCategory],
        junk: bool,
        request: AnalysisRequest,
    ) -> AnalysisCategory:
        lowered = (name or "").strip().lower()
        for category in categories:
            if category.name.lower() == lowered:
                return category
        text = f"{request.mail.subject}\n{request.mail.body_text()}".lower()
        return self.rule_engine.choose_category(text, categories, junk)

    def model_info(self, request: AnalysisRequest) -> ModelInfo:
        creds = self.llm.credentials(request.plugin_config)
        if creds is not None:
            return ModelInfo(
                provider=creds.provider,
                model=creds.model,
                mode="rules-fallback",
                llmEnabled=True,
                ragTool="BACKEND_SEARCH",
                fallbackUsed=True,
                fallbackReason=self.llm.get_last_error() or "大模型调用失败",
            )
        reason = "AI 插件已关闭" if not request.plugin_config.ai_plugin_enabled else "未配置 API Key"
        return ModelInfo(
            provider="RULES",
            model="deterministic-rules-v2",
            mode="rules-fallback",
            llmEnabled=False,
            ragTool="BACKEND_SEARCH",
            fallbackUsed=True,
            fallbackReason=reason,
        )
