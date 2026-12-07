from __future__ import annotations

from typing import Any

from app.llm.provider import LlmProvider, llm_provider
from app.schemas.plugin import (
    BackendOperation,
    ConfirmedActionExecuteRequest,
    ConfirmedActionExecuteResponse,
    PendingAction,
    PluginChatRequest,
    PluginChatResponse,
    ToolCallRecord,
)
from app.services.prompt_guard import (
    PROMPT_INJECTION_GUARD_INSTRUCTION,
    wrap_untrusted_email_content,
)
from app.services.rag_tool import RagTool
from app.services.rule_engine import RuleEngine, contains_cjk
from app.tools.backend_tools import BackendToolClient, to_mail_context


BACKEND_ACTION_EXECUTE_PATH = "/internal/v1/tools/mail-actions/execute"
ACTION_KEYWORDS: dict[str, tuple[str, dict[str, Any], str]] = {
    "MOVE_TO_JUNK": ("MOVE_TO_JUNK", {}, "移至垃圾邮件"),
    "ARCHIVE": ("ARCHIVE", {}, "归档邮件"),
    "RESTORE": ("RESTORE", {}, "从垃圾箱恢复"),
    "DELETE": ("DELETE", {}, "移入垃圾箱"),
    "MARK_READ": ("MARK_READ", {"read": True}, "标记为已读"),
    "MARK_UNREAD": ("MARK_UNREAD", {"read": False}, "标记为未读"),
    "STAR": ("STAR", {}, "添加星标"),
    "UNSTAR": ("UNSTAR", {}, "取消星标"),
    "SET_PRIORITY": ("SET_PRIORITY", {"priority": "HIGH"}, "设置优先级: HIGH"),
    "SET_CATEGORY": ("SET_CATEGORY", {}, "设置分类"),
}
LOW_RISK_ACTIONS = {"MARK_READ", "MARK_UNREAD", "STAR", "UNSTAR", "SET_PRIORITY", "SET_CATEGORY"}


class ToolRouter:
    def __init__(
        self,
        backend_tools: BackendToolClient | None = None,
        rag_tool: RagTool | None = None,
        llm: LlmProvider | None = None,
        rule_engine: RuleEngine | None = None,
    ) -> None:
        self.backend_tools = backend_tools or BackendToolClient()
        self.llm = llm or llm_provider
        self.rag_tool = rag_tool or RagTool(self.backend_tools, self.llm)
        self.rule_engine = rule_engine or RuleEngine()

    def chat(self, request: PluginChatRequest) -> PluginChatResponse:
        if not _plugin_enabled(request.plugin_config):
            return PluginChatResponse(
                status="DISABLED",
                answer="AI Plugin is disabled. Basic Mail Mode remains available.",
            )

        if request.scope == "GLOBAL":
            return self._handle_global(request)
        return self._handle_current_mail(request)

    def execute_action(self, request: ConfirmedActionExecuteRequest) -> ConfirmedActionExecuteResponse:
        if not _plugin_enabled(request.plugin_config):
            return ConfirmedActionExecuteResponse(
                status="DISABLED",
                actionId=request.action_id,
                execution="NONE",
                message="AI Plugin is disabled; no action was executed.",
            )

        if request.type not in ACTION_KEYWORDS:
            return ConfirmedActionExecuteResponse(
                status="REJECTED",
                actionId=request.action_id,
                execution="NONE",
                message=f"Unsupported action type: {request.type}.",
            )

        payload = _normalized_action_payload(request.payload)
        if request.type == "SET_CATEGORY" and payload.get("categoryId") is None:
            return ConfirmedActionExecuteResponse(
                status="REJECTED",
                actionId=request.action_id,
                execution="NONE",
                message="categoryId is required for SET_CATEGORY.",
            )

        if not request.confirmed and not _auto_write_enabled(request.tool_policy):
            return ConfirmedActionExecuteResponse(
                status="REJECTED",
                actionId=request.action_id,
                execution="NONE",
                message="Action was not confirmed and agentAutoWriteEnabled is false.",
            )

        return ConfirmedActionExecuteResponse(
            status="DELEGATED",
            actionId=request.action_id,
            execution="BACKEND_REQUIRED",
            backendOperation=BackendOperation(
                method="POST",
                path=BACKEND_ACTION_EXECUTE_PATH,
                payload=payload,
            ),
            message="Action confirmed; backend execution is required.",
        )

    def _handle_current_mail(self, request: PluginChatRequest) -> PluginChatResponse:
        action_type, _, _ = _detect_action(request.message)
        if action_type is not None:
            if _mail_item_id_from_context(request.context) is None:
                return PluginChatResponse(
                    status="FAILED",
                    answer="请先选择一封具体邮件（缺少 mailItemId 上下文），再执行邮件操作。",
                )
            if action_type == "SET_CATEGORY" and _resolve_category_id(request.message, request.context) is None:
                return PluginChatResponse(
                    status="FAILED",
                    answer="未在上下文或指令中找到目标分类（categoryId），请指定具体分类名称或 ID。",
                )

        pending_actions = self._mail_action_tool(request)
        if pending_actions:
            action = pending_actions[0]
            answer = (
                f"已准备操作“{action.label}”，等待确认后由后端执行。"
                if not _auto_write_enabled(request.tool_policy)
                else f"已根据自动写入策略准备操作“{action.label}”，即将委托后端执行。"
            )
            return PluginChatResponse(
                status="SUCCEEDED",
                answer=answer,
                tool_calls=[
                    ToolCallRecord(
                        tool="mail_action_tool",
                        status="PENDING",
                        input={"message": request.message, "agentAutoWriteEnabled": _auto_write_enabled(request.tool_policy)},
                        output={"pendingActions": [item.model_dump(by_alias=True) for item in pending_actions]},
                    )
                ],
                pending_actions=pending_actions,
            )

        mail_result = self.backend_tools.get_current_mail_context(request.context, request.user_id)
        tool_call = ToolCallRecord(
            tool="mail_context_tool",
            status="SUCCESS" if mail_result.ok else "FAILED",
            input={"scope": request.scope, "contextKeys": sorted(request.context.keys())},
            output=mail_result.data or {},
            source=(mail_result.data or {}).get("source"),
            error=mail_result.error,
        )
        if not mail_result.ok or mail_result.data is None:
            return PluginChatResponse(
                status="FAILED",
                answer="无法从后端获取当前邮件上下文，请确认邮件权限或稍后重试。",
                tool_calls=[tool_call],
            )

        mail = to_mail_context(mail_result.data)
        tool_calls = [tool_call]
        thread_context = ""
        if _wants_thread_context(request.message):
            thread_res = self.backend_tools.get_thread(mail.mail_id, int(request.user_id))
            tool_calls.append(
                ToolCallRecord(
                    tool="get_thread",
                    status="SUCCESS" if thread_res.ok else "FAILED",
                    input={"mailId": mail.mail_id},
                    output=thread_res.data or {},
                    source="BACKEND" if thread_res.ok else None,
                    error=thread_res.error,
                )
            )
            messages = (thread_res.data or {}).get("messages") or []
            if messages:
                thread_lines = [
                    f"- [{m.get('sentAt')}] {m.get('senderEmail')}: {(m.get('contentText') or '')[:160]}"
                    for m in messages[-5:]
                ]
                thread_context = "\n往来线索摘要：\n" + "\n".join(thread_lines)

        answer, mode, provider, model, fallback_reason = self._answer_current_mail_with_llm(
            request, mail.subject, mail.sender_email, mail.content_text + thread_context
        )
        return PluginChatResponse(
            status="SUCCEEDED",
            answer=answer,
            mode=mode,
            provider=provider,
            model=model,
            fallbackReason=fallback_reason,
            tool_calls=tool_calls,
        )

    def _handle_global(self, request: PluginChatRequest) -> PluginChatResponse:
        if _wants_account_list(request.message):
            uid = int(request.user_id) if str(request.user_id).isdigit() else 0
            acc_res = self.backend_tools.list_accounts(uid)
            records = (acc_res.data or {}).get("records") or []
            tc = ToolCallRecord(
                tool="list_accounts",
                status="SUCCESS" if acc_res.ok else "FAILED",
                input={"userId": uid},
                output={"records": records},
                source="BACKEND" if acc_res.ok else None,
                error=acc_res.error,
            )
            if acc_res.ok:
                if not records:
                    answer = "当前尚未绑定任何邮箱账户，可在“设置 → 邮箱账户”中添加或开通。"
                else:
                    lines = [f"当前共绑定 {len(records)} 个邮箱账户："]
                    for idx, acc in enumerate(records, 1):
                        lines.append(
                            f"{idx}. {acc.get('displayName') or acc.get('emailAddress')} "
                            f"<{acc.get('emailAddress')}> [{acc.get('providerType')} · {acc.get('status')}]"
                        )
                    answer = "\n".join(lines)
                return PluginChatResponse(
                    status="SUCCEEDED",
                    answer=answer,
                    mode="tools",
                    provider="BACKEND",
                    model="structured-tools-v1",
                    tool_calls=[tc],
                )

        records, tool_call, source = self.rag_tool.search(
            request.user_id,
            request.message,
            request.context,
            request.plugin_config,
        )

        if source == "BACKEND":
            if not records:
                return PluginChatResponse(
                    status="SUCCEEDED",
                    answer=f"已检索你的全部已同步邮箱，未找到与“{request.message}”匹配的真实邮件。可以尝试更换关键词，或先同步对应外部邮箱。",
                    mode="rag-search",
                    provider="RULES",
                    model="hybrid-rrf-v1",
                    tool_calls=[tool_call],
                )
            context_block = wrap_untrusted_email_content(
                "\n".join(
                    f"[#{idx}] 主题：{r.get('subject')} | 所属账户：{r.get('accountEmail') or '默认邮箱'} | "
                    f"发件人：{r.get('senderEmail')} | 文件夹：{r.get('folder')} | 时间：{r.get('receivedAt') or ''} | "
                    f"片段：{r.get('snippet')}"
                    for idx, r in enumerate(records, 1)
                )
            )
            creds = self.llm.credentials(request.plugin_config)
            llm_answer = self.llm.answer(
                system=(
                    "你是 SmartMail 全局邮箱助手。请严格基于检索到的真实邮件片段回答用户问题，"
                    "回答中可使用 [#1]、[#2] 等编号引用邮件来源，并明确说明所属账户与发件人，绝不编造邮件中没有的信息。\n"
                    + PROMPT_INJECTION_GUARD_INSTRUCTION
                ),
                question=request.message,
                context=context_block,
                plugin_config=request.plugin_config,
            )
            if llm_answer and creds is not None:
                return PluginChatResponse(
                    status="SUCCEEDED",
                    answer=llm_answer,
                    mode="llm",
                    provider=creds.provider,
                    model=creds.model,
                    fallbackReason=None,
                    tool_calls=[tool_call],
                )
            retrieval_mode = (tool_call.output or {}).get("retrievalMode") or "HYBRID_RRF_LOCAL"
            lines = [f"已通过 {retrieval_mode} 检索引擎在真实邮箱中找到 {len(records)} 封相关邮件："]
            for idx, r in enumerate(records, 1):
                acc_tag = f"[{r.get('accountEmail')}] " if r.get("accountEmail") else ""
                lines.append(
                    f"[#{idx}] {acc_tag}【{r.get('subject')}】（发件人 {r.get('senderEmail') or '未知'}）：{r.get('snippet') or '无正文预览'}"
                )
            fallback_reason = (self.llm.get_last_error() or "大模型调用失败") if creds is not None else "未配置 API Key"
            return PluginChatResponse(
                status="SUCCEEDED",
                answer="\n".join(lines),
                mode="rules-fallback",
                provider="RULES",
                model="hybrid-rrf-v1",
                fallbackReason=fallback_reason,
                tool_calls=[tool_call],
            )

        return PluginChatResponse(
            status="PARTIAL",
            answer="当前无法连接后端真实邮件检索引擎，为保障信息真实性与隐私安全，已停止生成回答。请检查后端服务状态后重试。",
            mode="unavailable",
            provider="BACKEND",
            model="hybrid-rrf-v1",
            fallbackReason=tool_call.error or "真实邮件检索服务不可达",
            tool_calls=[tool_call],
        )

    def _answer_current_mail_with_llm(
        self,
        request: PluginChatRequest,
        subject: str,
        sender: str,
        content: str,
    ) -> tuple[str, str, str, str, str | None]:
        creds = self.llm.credentials(request.plugin_config)
        safe_context = wrap_untrusted_email_content(f"发件人：{sender}\n主题：{subject}\n正文：\n{content}")
        llm_answer = self.llm.answer(
            system=(
                "你是 SmartMail 当前邮件智能助手。请严格依据当前邮件内容回答用户问题，保持简洁准确，不要编造邮件中没有的信息。\n"
                + PROMPT_INJECTION_GUARD_INSTRUCTION
            ),
            question=request.message,
            context=safe_context,
            plugin_config=request.plugin_config,
        )
        if llm_answer and creds is not None:
            return llm_answer, "llm", creds.provider, creds.model, None
        fallback_reason = (self.llm.get_last_error() or "大模型调用失败") if creds is not None else "未配置 API Key"
        return (
            _answer_current_mail(request.message, subject, sender, content, self.rule_engine),
            "rules-fallback",
            "RULES",
            "deterministic-rules-v2",
            fallback_reason,
        )

    def _mail_action_tool(self, request: PluginChatRequest) -> list[PendingAction]:
        action_type, payload, label = _detect_action(request.message)
        if action_type is None:
            return []

        auto_write = _auto_write_enabled(request.tool_policy)
        reason = (
            "agentAutoWriteEnabled=true and action is whitelisted; backend delegation required."
            if auto_write
            else "agentAutoWriteEnabled=false; user confirmation is required."
        )
        mail_item_id = _mail_item_id_from_context(request.context)
        full_payload = {**payload}
        full_payload["mailItemId"] = mail_item_id
        if action_type == "SET_PRIORITY":
            priority = _detect_priority_level(request.message)
            full_payload["priority"] = priority
            label = f"设置优先级: {priority}"
        elif action_type == "SET_CATEGORY":
            category_id, category_name = _resolve_category(request.message, request.context)
            full_payload["categoryId"] = category_id
            if category_name:
                label = f"分类到 {category_name}"
        full_payload["userId"] = request.user_id
        risk_level = "LOW" if action_type in LOW_RISK_ACTIONS else "MEDIUM"
        return [
            PendingAction(
                actionId=_action_id(request.session_id, action_type, mail_item_id),
                type=action_type,
                label=label or action_type,
                payload=full_payload,
                reason=reason,
                riskLevel=risk_level,
                status="PENDING",
                execution="BACKEND_REQUIRED",
            )
        ]


def _plugin_enabled(plugin_config: dict[str, Any]) -> bool:
    for key in ("aiPluginEnabled", "enabled", "pluginEnabled"):
        if key in plugin_config:
            return bool(plugin_config[key])
    return True


def _auto_write_enabled(tool_policy: dict[str, Any]) -> bool:
    return bool(tool_policy.get("agentAutoWriteEnabled", False))


def _detect_action(message: str) -> tuple[Any, dict[str, Any], str | None]:
    text = message.lower()
    if any(word in text for word in ("垃圾", "junk", "spam")) and any(word in text for word in ("移", "move", "标为", "mark", "放")):
        return ACTION_KEYWORDS["MOVE_TO_JUNK"]
    if any(word in text for word in ("归档", "archive")):
        return ACTION_KEYWORDS["ARCHIVE"]
    if any(word in text for word in ("恢复", "restore")) and any(word in text for word in ("邮件", "垃圾", "mail", "trash")):
        return ACTION_KEYWORDS["RESTORE"]
    if any(word in text for word in ("删除", "删掉", "移入垃圾箱", "delete", "trash")):
        return ACTION_KEYWORDS["DELETE"]
    if any(word in text for word in ("取消星标", "去星", "unstar")):
        return ACTION_KEYWORDS["UNSTAR"]
    if any(word in text for word in ("标星", "星标", "加星", "star")) and any(word in text for word in ("标", "加", "设", "mark", "set", "star")):
        return ACTION_KEYWORDS["STAR"]
    if any(word in text for word in ("未读", "unread")) and any(word in text for word in ("标", "mark", "设", "set")):
        return ACTION_KEYWORDS["MARK_UNREAD"]
    if any(word in text for word in ("已读", "read")) and any(word in text for word in ("标", "mark", "设", "set")):
        return ACTION_KEYWORDS["MARK_READ"]
    if any(word in text for word in ("优先级", "priority", "重要", "urgent", "高优", "紧急")) and any(word in text for word in ("设", "set", "标", "mark", "改", "调")):
        return ACTION_KEYWORDS["SET_PRIORITY"]
    if any(word in text for word in ("分类", "category", "标签", "label")) and any(word in text for word in ("设", "set", "标", "mark", "加", "add", "归类", "移到", "移至", "分到", "分类到", "归到", "放")):
        return ACTION_KEYWORDS["SET_CATEGORY"]
    return None, {}, None


def _wants_account_list(message: str) -> bool:
    text = message.lower()
    return any(cue in text for cue in ("绑定了哪些邮箱", "哪些邮箱账户", "邮箱账户状态", "我的邮箱账户", "list accounts", "which accounts"))


def _wants_thread_context(message: str) -> bool:
    text = message.lower()
    return any(cue in text for cue in ("往来", "上下文", "之前聊过", "历史消息", "thread", "conversation history"))


def _detect_priority_level(message: str) -> str:
    text = message.lower()
    if any(word in text for word in ("urgent", "紧急", "最高")):
        return "URGENT"
    if any(word in text for word in ("low", "低")):
        return "LOW"
    if any(word in text for word in ("normal", "普通", "正常", "中")):
        return "NORMAL"
    return "HIGH"


def _mail_item_id_from_context(context: dict[str, Any]) -> Any:
    return context.get("mailItemId") or context.get("mail_item_id") or context.get("mailId") or context.get("mail_id")


def _resolve_category_id(message: str, context: dict[str, Any]) -> Any:
    category_id, _ = _resolve_category(message, context)
    return category_id


def _resolve_category(message: str, context: dict[str, Any]) -> tuple[Any, str | None]:
    explicit = context.get("categoryId") or context.get("category_id")
    categories = context.get("userCategories") or context.get("categories") or []
    if explicit is not None:
        name = None
        for cat in categories:
            if isinstance(cat, dict) and str(cat.get("id")) == str(explicit):
                name = str(cat.get("name"))
                break
        return explicit, name
    lowered = message.lower()
    for cat in categories:
        if isinstance(cat, dict):
            cat_name = str(cat.get("name") or "").strip()
            cat_id = cat.get("id")
            if cat_name and cat_id is not None and cat_name.lower() in lowered:
                return cat_id, cat_name
    return None, None


def _normalized_action_payload(payload: dict[str, Any]) -> dict[str, Any]:
    normalized = dict(payload)
    mail_item_id = _mail_item_id_from_context(normalized)
    for legacy_key in ("mailId", "mail_id", "mail_item_id"):
        normalized.pop(legacy_key, None)
    if mail_item_id is not None:
        normalized["mailItemId"] = mail_item_id
    return normalized


def _action_id(session_id: str, action_type: str, mail_item_id: Any) -> str:
    mail_part = "unknown" if mail_item_id is None else str(mail_item_id)
    return f"{session_id}:{mail_part}:{action_type}".replace(" ", "-")


def _extract_search_query(message: str) -> str:
    cleaned = message.strip()
    stop_phrases = (
        "帮我找", "帮我查", "查找", "搜索", "有哪些", "有没有", "关于", "的邮件", "邮件", "最近", "请", "一下",
        "find", "search", "recent", "emails", "email", "about", "what", "are", "there", "any",
    )
    lowered = cleaned.lower()
    for phrase in stop_phrases:
        lowered = lowered.replace(phrase, " ")
    tokens = [tok for tok in lowered.split() if len(tok) >= 1]
    return " ".join(tokens).strip() or cleaned


def _answer_current_mail(
    message: str,
    subject: str,
    sender: str,
    content: str,
    rule_engine: RuleEngine | None = None,
) -> str:
    text = message.lower()
    engine = rule_engine or RuleEngine()
    summary = _shorten(content)
    actions = engine._extract_action_items(content)
    if any(word in text for word in ("做什么", "需要我", "待办", "action", "todo", "task")):
        if actions:
            todo = "；".join(actions[:3])
            return f"这封邮件来自 {sender}，主题是“{subject}”。建议重点处理以下事项：{todo}。"
        return f"这封邮件来自 {sender}，主题是“{subject}”。请先核对邮件正文要点：{summary}"
    if any(word in text for word in ("回复", "reply", "草稿", "draft")):
        draft = engine.reply_text(subject, content, sender)
        return f"参考回复草稿：\n{draft}"
    if any(word in text for word in ("安全", "safe", "phishing", "钓鱼", "风险")):
        risk = (
            "存在外部链接或账号/密码/紧急催促措辞，建议人工核验发件人身份和链接域名，切勿直接透露验证码或密码。"
            if _looks_risky(content)
            else "未在正文中检测到明显的钓鱼或高风险特征，但仍建议核验发件人与附件来源。"
        )
        return f"安全判断：{risk} 发件人：{sender}；主题：“{subject}”。"
    if contains_cjk(message) or contains_cjk(subject + content):
        return f"当前邮件来自 {sender}，主题为“{subject}”。核心内容：{summary}"
    return f'Email from {sender} regarding "{subject}". Summary: {summary}'


def _shorten(content: str) -> str:
    cleaned = " ".join(content.split())
    return cleaned[:180] + ("..." if len(cleaned) > 180 else "")


def _looks_risky(content: str) -> bool:
    lowered = content.lower()
    return any(
        token in lowered
        for token in (
            "password", "verify", "urgent", "http://", "https://", "click here",
            "验证码", "密码", "立即", "点击", "转账", "汇款", "冻结",
        )
    )
