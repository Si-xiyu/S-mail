from fastapi import APIRouter, Depends, Header, HTTPException

from app.core.config import settings
from app.llm.provider import llm_provider
from app.schemas.agent import (
    AgentTaskRequest,
    AgentTaskResponse,
    AnalysisRequest,
    AnalysisResponse,
    LlmTestRequest,
    LlmTestResponse,
    LlmUsage,
    PluginCapabilities,
    PluginHealthResponse,
)
from app.schemas.plugin import (
    ConfirmedActionExecuteRequest,
    ConfirmedActionExecuteResponse,
    PluginChatRequest,
    PluginChatResponse,
)
from app.schemas.writing import (
    ComposeRequest,
    ComposeResponse,
    DailyBriefingRequest,
    DailyBriefingResponse,
    PreSendCheckRequest,
    PreSendCheckResponse,
    RewriteRequest,
    RewriteResponse,
)
from app.services.agent_loop import SmartMailAgent
from app.services.analysis_provider import RulesAnalysisProvider
from app.services.tool_router import ToolRouter
from app.services.writing_service import WritingAndBriefingService

router = APIRouter()
plugin_router = APIRouter(prefix="/plugin/v1/agent", tags=["agent-plugin"])
agent = SmartMailAgent()
analysis_provider = RulesAnalysisProvider()
tool_router = ToolRouter()
writing_service = WritingAndBriefingService()


def verify_plugin_token(x_plugin_token: str | None = Header(default=None, alias="X-Plugin-Token")) -> None:
    if settings.require_plugin_token and x_plugin_token != settings.plugin_token:
        raise HTTPException(status_code=403, detail="Invalid plugin token")


@router.get("/plugin/v1/health", response_model=PluginHealthResponse, tags=["plugin"])
def plugin_health() -> PluginHealthResponse:
    return PluginHealthResponse(
        pluginVersion=settings.plugin_version,
        capabilities=PluginCapabilities(
            rules=True,
            llm=True,
            currentMailAgent=True,
            ragTool="HYBRID_RRF_BACKEND",
        ),
        provider="USER_MANAGED",
        model="byok-openai-compatible",
        llmUsage=LlmUsage(**llm_provider.usage.snapshot()),
    )


@router.post(
    "/plugin/v1/llm/test",
    response_model=LlmTestResponse,
    tags=["plugin"],
    dependencies=[Depends(verify_plugin_token)],
)
def test_llm_connection(request: LlmTestRequest) -> LlmTestResponse:
    result = llm_provider.test_connection(
        provider=request.provider,
        base_url=request.base_url,
        model=request.model,
        api_key=request.api_key,
    )
    return LlmTestResponse(**result)


@router.post(
    "/plugin/v1/analysis/mail",
    response_model=AnalysisResponse,
    tags=["plugin"],
    dependencies=[Depends(verify_plugin_token)],
)
def analyze_mail(request: AnalysisRequest) -> AnalysisResponse:
    model_info = analysis_provider.model_info(request)
    if not request.plugin_config.ai_plugin_enabled:
        return AnalysisResponse(
            status="DISABLED",
            summary=[],
            category=None,
            junk=False,
            priority=None,
            priorityScore=0,
            riskLevel="LOW",
            riskHints=[],
            modelInfo=model_info,
        )

    return analysis_provider.analyze(request)


@router.post("/api/v1/agent/tasks", response_model=AgentTaskResponse, tags=["agent"])
def run_task(request: AgentTaskRequest) -> AgentTaskResponse:
    return agent.run(request)


@plugin_router.post("/chat", response_model=PluginChatResponse, dependencies=[Depends(verify_plugin_token)])
def chat(request: PluginChatRequest) -> PluginChatResponse:
    return tool_router.chat(request)


@plugin_router.post(
    "/actions/execute",
    response_model=ConfirmedActionExecuteResponse,
    dependencies=[Depends(verify_plugin_token)],
)
def execute_action(request: ConfirmedActionExecuteRequest) -> ConfirmedActionExecuteResponse:
    return tool_router.execute_action(request)


@router.post(
    "/plugin/v1/writing/compose",
    response_model=ComposeResponse,
    tags=["plugin-writing"],
    dependencies=[Depends(verify_plugin_token)],
)
def compose_mail(request: ComposeRequest) -> ComposeResponse:
    return writing_service.compose(request)


@router.post(
    "/plugin/v1/writing/rewrite",
    response_model=RewriteResponse,
    tags=["plugin-writing"],
    dependencies=[Depends(verify_plugin_token)],
)
def rewrite_mail(request: RewriteRequest) -> RewriteResponse:
    return writing_service.rewrite(request)


@router.post(
    "/plugin/v1/writing/pre-send-check",
    response_model=PreSendCheckResponse,
    tags=["plugin-writing"],
    dependencies=[Depends(verify_plugin_token)],
)
def pre_send_check(request: PreSendCheckRequest) -> PreSendCheckResponse:
    return writing_service.pre_send_check(request)


@router.post(
    "/plugin/v1/briefing/daily",
    response_model=DailyBriefingResponse,
    tags=["plugin-briefing"],
    dependencies=[Depends(verify_plugin_token)],
)
def daily_briefing(request: DailyBriefingRequest) -> DailyBriefingResponse:
    return writing_service.daily_briefing(request)
