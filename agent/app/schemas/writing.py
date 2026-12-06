from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, Field

from app.schemas.agent import PluginConfig

WritingTone = Literal["FORMAL", "FRIENDLY", "CONCISE", "APOLOGY", "URGENT"]
WritingLanguage = Literal["ZH", "EN"]
RewriteAction = Literal[
    "FORMAL",
    "CONCISE",
    "EXPAND",
    "PROOFREAD",
    "TRANSLATE_EN",
    "TRANSLATE_ZH",
]


class ComposeRequest(BaseModel):
    intent: str
    tone: WritingTone = "FORMAL"
    language: WritingLanguage = "ZH"
    recipients: list[str] = Field(default_factory=list)
    context: str | None = None
    plugin_config: PluginConfig = Field(default_factory=PluginConfig, alias="pluginConfig")

    model_config = {"populate_by_name": True}


class ComposeResponse(BaseModel):
    subject: str
    content: str
    mode: str = "rules-fallback"
    provider: str = "RULES"
    model: str = "deterministic-rules-v2"
    fallback_reason: str | None = Field(default=None, alias="fallbackReason")

    model_config = {"populate_by_name": True}


class RewriteRequest(BaseModel):
    content: str
    action: RewriteAction = "FORMAL"
    subject: str | None = None
    plugin_config: PluginConfig = Field(default_factory=PluginConfig, alias="pluginConfig")

    model_config = {"populate_by_name": True}


class RewriteResponse(BaseModel):
    content: str
    mode: str = "rules-fallback"
    provider: str = "RULES"
    model: str = "deterministic-rules-v2"
    fallback_reason: str | None = Field(default=None, alias="fallbackReason")

    model_config = {"populate_by_name": True}


class PreSendCheckRequest(BaseModel):
    subject: str = ""
    content: str = ""
    recipients: list[str] = Field(default_factory=list)
    attachment_count: int = Field(default=0, alias="attachmentCount")
    plugin_config: PluginConfig = Field(default_factory=PluginConfig, alias="pluginConfig")

    model_config = {"populate_by_name": True}


class PreSendIssue(BaseModel):
    type: str
    severity: Literal["HIGH", "MEDIUM", "LOW"] = "MEDIUM"
    message: str
    suggestion: str = ""


class PreSendCheckResponse(BaseModel):
    needs_attention: bool = Field(alias="needsAttention")
    issues: list[PreSendIssue] = Field(default_factory=list)
    suggested_subject: str | None = Field(default=None, alias="suggestedSubject")
    suggested_content: str | None = Field(default=None, alias="suggestedContent")
    mode: str = "rules-fallback"
    provider: str = "RULES"
    model: str = "deterministic-rules-v2"
    fallback_reason: str | None = Field(default=None, alias="fallbackReason")

    model_config = {"populate_by_name": True}


class BriefingMailInput(BaseModel):
    mail_item_id: int = Field(alias="mailItemId")
    subject: str = ""
    sender_email: str = Field(default="", alias="senderEmail")
    received_at: str | None = Field(default=None, alias="receivedAt")
    read: bool = False
    priority: str = "NORMAL"
    snippet: str = ""
    summary: list[str] = Field(default_factory=list)

    model_config = {"populate_by_name": True}


class DailyBriefingRequest(BaseModel):
    mails: list[BriefingMailInput] = Field(default_factory=list)
    plugin_config: PluginConfig = Field(default_factory=PluginConfig, alias="pluginConfig")

    model_config = {"populate_by_name": True}


class BriefingTodoItem(BaseModel):
    title: str
    deadline: str | None = None
    priority: str = "NORMAL"
    mail_item_id: int | None = Field(default=None, alias="mailItemId")
    subject: str | None = None

    model_config = {"populate_by_name": True}


class DailyBriefingResponse(BaseModel):
    overview: str
    highlights: list[str] = Field(default_factory=list)
    todos: list[BriefingTodoItem] = Field(default_factory=list)
    mail_count: int = Field(default=0, alias="mailCount")
    unread_count: int = Field(default=0, alias="unreadCount")
    mode: str = "rules-fallback"
    provider: str = "RULES"
    model: str = "deterministic-rules-v2"
    fallback_reason: str | None = Field(default=None, alias="fallbackReason")

    model_config = {"populate_by_name": True}
