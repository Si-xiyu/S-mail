from __future__ import annotations

import re
from typing import Any

from app.llm.provider import LlmProvider, _parse_json_object, llm_provider
from app.schemas.writing import (
    BriefingMailInput,
    BriefingTodoItem,
    ComposeRequest,
    ComposeResponse,
    DailyBriefingRequest,
    DailyBriefingResponse,
    PreSendCheckRequest,
    PreSendCheckResponse,
    PreSendIssue,
    RewriteRequest,
    RewriteResponse,
)
from app.services.prompt_guard import (
    PROMPT_INJECTION_GUARD_INSTRUCTION,
    wrap_untrusted_email_content,
)
from app.services.rule_engine import RuleEngine

TONE_LABELS: dict[str, str] = {
    "FORMAL": "正式得体、礼貌专业",
    "FRIENDLY": "友好亲切、自然真诚",
    "CONCISE": "简明扼要、直奔主题",
    "APOLOGY": "诚恳致歉、积极补救",
    "URGENT": "清晰紧迫、明确截止时间",
}

REWRITE_INSTRUCTIONS: dict[str, str] = {
    "FORMAL": "将邮件正文润色为更加正式、得体、专业的商务/学术表达，保持原意不变。",
    "CONCISE": "精简邮件正文，去除冗余措辞，保留核心信息与关键行动项。",
    "EXPAND": "适度补充礼貌问候、背景衔接和礼貌收尾，使邮件更完整充实，但不要编造新事实。",
    "PROOFREAD": "修正错别字、标点错误、语病和不通顺之处，尽量保留原有风格与结构。",
    "TRANSLATE_EN": "Translate this email body into natural, polite, professional English.",
    "TRANSLATE_ZH": "将这封邮件正文翻译为自然流畅、得体专业的中文。",
}

ATTACHMENT_CUES = ("附件", "附上", "见附", "attached", "attachment", "enclosed", "see attached")
PLACEHOLDER_RE = re.compile(r"(\[待填写[^\]]*\]|\[请填写[^\]]*\]|TODO|FIXME|XXX|（请填写[^）]*）)")


class WritingAndBriefingService:
    def __init__(self, llm: LlmProvider | None = None, rule_engine: RuleEngine | None = None) -> None:
        self.llm = llm or llm_provider
        self.rules = rule_engine or RuleEngine()

    # ---------------------------------------------------------------- compose
    def compose(self, request: ComposeRequest) -> ComposeResponse:
        creds = self.llm.credentials(request.plugin_config)
        if creds is not None:
            tone_desc = TONE_LABELS.get(request.tone, "正式得体")
            lang_desc = "English" if request.language == "EN" else "简体中文"
            recipients_str = ", ".join(request.recipients) if request.recipients else "未指定"
            extra_ctx = f"\n补充背景：{request.context}" if request.context else ""
            raw = self.llm.complete(
                [
                    {
                        "role": "system",
                        "content": (
                            "你是 SmartMail 专业邮件写作助手。根据用户意图撰写一封可直接发送的邮件，"
                            '只输出 JSON 对象：{"subject": "邮件主题", "content": "邮件正文"}。'
                            "不要编造具体金额、日期或附件链接，不要输出 Markdown 代码块以外的多余说明。"
                        ),
                    },
                    {
                        "role": "user",
                        "content": (
                            f"写作需求：{request.intent}\n"
                            f"收件人：{recipients_str}\n"
                            f"语气风格：{tone_desc}\n"
                            f"输出语言：{lang_desc}{extra_ctx}"
                        ),
                    },
                ],
                request.plugin_config,
                json_mode=True,
                temperature=0.5,
            )
            if raw:
                data = _parse_json_object(raw)
                subject = str((data or {}).get("subject") or "").strip()
                content = str((data or {}).get("content") or "").strip()
                if subject and content:
                    return ComposeResponse(
                        subject=subject,
                        content=content,
                        mode="llm",
                        provider=creds.provider,
                        model=creds.model,
                        fallbackReason=None,
                    )

        fallback_reason = (self.llm.get_last_error() or "大模型调用失败") if creds is not None else "未配置 API Key"
        subject, content = _compose_fallback(request)
        return ComposeResponse(
            subject=subject,
            content=content,
            mode="rules-fallback",
            provider="RULES",
            model="deterministic-rules-v2",
            fallbackReason=fallback_reason,
        )

    # ---------------------------------------------------------------- rewrite
    def rewrite(self, request: RewriteRequest) -> RewriteResponse:
        creds = self.llm.credentials(request.plugin_config)
        instruction = REWRITE_INSTRUCTIONS.get(request.action, REWRITE_INSTRUCTIONS["FORMAL"])
        if creds is not None:
            subject_hint = f"邮件主题：{request.subject}\n" if request.subject else ""
            raw = self.llm.complete(
                [
                    {
                        "role": "system",
                        "content": "你是 SmartMail 邮件润色助手。只返回改写后的邮件正文纯文本，不要添加前后解释或引号。",
                    },
                    {
                        "role": "user",
                        "content": f"润色要求：{instruction}\n{subject_hint}原正文：\n{request.content}",
                    },
                ],
                request.plugin_config,
                temperature=0.3,
            )
            if raw:
                return RewriteResponse(
                    content=raw.strip(),
                    mode="llm",
                    provider=creds.provider,
                    model=creds.model,
                    fallbackReason=None,
                )

        fallback_reason = (self.llm.get_last_error() or "大模型调用失败") if creds is not None else "未配置 API Key"
        return RewriteResponse(
            content=_rewrite_fallback(request.content, request.action),
            mode="rules-fallback",
            provider="RULES",
            model="deterministic-rules-v2",
            fallbackReason=fallback_reason,
        )

    # --------------------------------------------------------- pre-send check
    def pre_send_check(self, request: PreSendCheckRequest) -> PreSendCheckResponse:
        det_issues = _deterministic_pre_send_issues(request)
        creds = self.llm.credentials(request.plugin_config)

        if creds is not None:
            raw = self.llm.complete(
                [
                    {
                        "role": "system",
                        "content": (
                            "你是 SmartMail 发信前静默质检助手。请检查邮件是否存在确实需要提醒发件人的问题"
                            "（如：正文提到附件但 attachmentCount 为 0、明显错别字/语病、语气生硬冒犯、核心时间/事项未写清或含未替换占位符）。"
                            "如果邮件整体清晰得体、没有明显硬伤，务必返回 needsAttention=false 且 issues=[]，不要吹毛求疵。"
                            "只输出一个 JSON 对象："
                            '{"needsAttention": true|false, '
                            '"issues": [{"type": "TYPO|TONE|MISSING_ATTACHMENT|CLARITY", "severity": "HIGH|MEDIUM|LOW", "message": "简明问题描述", "suggestion": "具体修改建议"}], '
                            '"suggestedSubject": "可选优化主题或null", '
                            '"suggestedContent": "仅在 needsAttention=true 时提供完整修改后正文，否则null"}'
                        ),
                    },
                    {
                        "role": "user",
                        "content": (
                            f"收件人数量：{len(request.recipients)}\n"
                            f"已添加附件数：{request.attachment_count}\n"
                            f"主题：{request.subject}\n"
                            f"正文：\n{request.content}"
                        ),
                    },
                ],
                request.plugin_config,
                json_mode=True,
                temperature=0.1,
                timeout_seconds=5.5,
            )
            if raw:
                data = _parse_json_object(raw)
                if data is not None:
                    issues = _parse_llm_issues(data.get("issues"))
                    issues = _merge_issues(det_issues, issues)
                    needs = bool(data.get("needsAttention", False)) or bool(issues)
                    suggested_subject = _opt_str(data.get("suggestedSubject")) if needs else None
                    suggested_content = _opt_str(data.get("suggestedContent")) if needs else None
                    return PreSendCheckResponse(
                        needsAttention=needs,
                        issues=issues,
                        suggestedSubject=suggested_subject,
                        suggestedContent=suggested_content,
                        mode="llm",
                        provider=creds.provider,
                        model=creds.model,
                        fallbackReason=None,
                    )

        fallback_reason = (self.llm.get_last_error() or "检查超时或调用失败") if creds is not None else "未配置 API Key"
        return PreSendCheckResponse(
            needsAttention=bool(det_issues),
            issues=det_issues,
            suggestedSubject=None,
            suggestedContent=None,
            mode="rules-fallback",
            provider="RULES",
            model="deterministic-rules-v2",
            fallbackReason=fallback_reason,
        )

    # --------------------------------------------------------- daily briefing
    def daily_briefing(self, request: DailyBriefingRequest) -> DailyBriefingResponse:
        mails = request.mails[:15]
        mail_count = len(mails)
        unread_count = sum(1 for m in mails if not m.read)
        if not mails:
            return DailyBriefingResponse(
                overview="当前收件箱暂无需要汇总的邮件。",
                highlights=[],
                todos=[],
                mailCount=0,
                unreadCount=0,
                mode="rules-fallback",
                provider="RULES",
                model="deterministic-rules-v2",
                fallbackReason=None,
            )

        valid_ids = {m.mail_item_id: m for m in mails}
        creds = self.llm.credentials(request.plugin_config)
        if creds is not None:
            mail_lines = []
            for m in mails:
                summary_text = "；".join(m.summary) if m.summary else (m.snippet or "")
                mail_lines.append(
                    f"[mailItemId={m.mail_item_id}] 未读={'是' if not m.read else '否'} | "
                    f"优先级={m.priority} | 发件人={m.sender_email} | 主题={m.subject} | 摘要={summary_text[:160]}"
                )
            raw = self.llm.complete(
                [
                    {
                        "role": "system",
                        "content": (
                            "你是 SmartMail 每日邮箱简报助手。请阅读用户的收件箱邮件列表，汇总核心要闻与待办事项，"
                            "只输出一个 JSON 对象："
                            '{"overview": "不超过80字的今日收件箱总览", '
                            '"highlights": ["3到5条重要邮件要闻"], '
                            '"todos": [{"title": "待办事项", "deadline": "截止时间或null", "priority": "URGENT|HIGH|NORMAL|LOW", "mailItemId": 数字ID}]}。'
                            "mailItemId 必须严格来自输入邮件列表，不要编造不存在的邮件。\n"
                            + PROMPT_INJECTION_GUARD_INSTRUCTION
                        ),
                    },
                    {"role": "user", "content": wrap_untrusted_email_content("\n".join(mail_lines))},
                ],
                request.plugin_config,
                json_mode=True,
                temperature=0.2,
            )
            if raw:
                data = _parse_json_object(raw)
                if data is not None and _opt_str(data.get("overview")):
                    highlights = [str(h).strip() for h in (data.get("highlights") or []) if str(h).strip()][:5]
                    todos = _parse_todos(data.get("todos"), valid_ids)
                    return DailyBriefingResponse(
                        overview=str(data["overview"]).strip(),
                        highlights=highlights,
                        todos=todos,
                        mailCount=mail_count,
                        unreadCount=unread_count,
                        mode="llm",
                        provider=creds.provider,
                        model=creds.model,
                        fallbackReason=None,
                    )

        fallback_reason = (self.llm.get_last_error() or "大模型调用失败") if creds is not None else "未配置 API Key"
        overview, highlights, todos = _briefing_fallback(mails, unread_count, self.rules)
        return DailyBriefingResponse(
            overview=overview,
            highlights=highlights,
            todos=todos,
            mailCount=mail_count,
            unreadCount=unread_count,
            mode="rules-fallback",
            provider="RULES",
            model="deterministic-rules-v2",
            fallbackReason=fallback_reason,
        )


def _compose_fallback(request: ComposeRequest) -> tuple[str, str]:
    intent = request.intent.strip()
    recipient_hint = request.recipients[0].split("@")[0] if request.recipients else ("Team" if request.language == "EN" else "老师/同事")
    if request.language == "EN":
        subject = f"Regarding: {intent[:48]}" if intent else "Follow-up"
        greeting = f"Dear {recipient_hint}," if request.tone in ("FORMAL", "APOLOGY") else f"Hi {recipient_hint},"
        closing = "Sincerely," if request.tone in ("FORMAL", "APOLOGY") else "Best regards,"
        body = (
            f"{greeting}\n\n"
            f"I am writing to share an update regarding: {intent}.\n"
            "Please let me know if you have any questions or need further details.\n\n"
            f"{closing}"
        )
        return subject, body

    subject = intent[:36] if intent else "工作沟通"
    salutation = f"您好，{recipient_hint}：" if request.tone in ("FORMAL", "APOLOGY") else f"{recipient_hint} 您好："
    apology_prefix = "非常抱歉给您带来不便，" if request.tone == "APOLOGY" else ""
    urgent_suffix = "\n烦请优先查看并在方便时尽快回复，谢谢！" if request.tone == "URGENT" else "\n如有任何需要补充的信息，请随时联系我。"
    body = f"{salutation}\n\n{apology_prefix}关于“{intent}”，特写信与您沟通同步。{urgent_suffix}\n\n祝好！"
    return subject, body


def _rewrite_fallback(content: str, action: str) -> str:
    cleaned = re.sub(r"\n{3,}", "\n\n", content.strip())
    if action == "CONCISE":
        lines = [line.strip() for line in cleaned.splitlines() if line.strip()]
        return "\n".join(lines[:4])
    if action == "FORMAL" and not cleaned.startswith(("您好", "尊敬的", "Dear")):
        return f"您好：\n\n{cleaned}\n\n感谢您的支持与配合，祝工作顺利！"
    return cleaned


def _deterministic_pre_send_issues(request: PreSendCheckRequest) -> list[PreSendIssue]:
    issues: list[PreSendIssue] = []
    combined = f"{request.subject}\n{request.content}".lower()
    if request.attachment_count <= 0 and any(cue in combined for cue in ATTACHMENT_CUES):
        issues.append(
            PreSendIssue(
                type="MISSING_ATTACHMENT",
                severity="HIGH",
                message="正文中提到了“附件”，但当前邮件尚未添加任何附件。",
                suggestion="请在发送前确认是否需要上传附件，或修改正文描述。",
            )
        )
    match = PLACEHOLDER_RE.search(f"{request.subject}\n{request.content}")
    if match:
        issues.append(
            PreSendIssue(
                type="CLARITY",
                severity="MEDIUM",
                message=f"检测到未替换的占位符文本：{match.group(0)}",
                suggestion="请将其替换为实际内容后再发送。",
            )
        )
    return issues


def _parse_llm_issues(raw_issues: Any) -> list[PreSendIssue]:
    if not isinstance(raw_issues, list):
        return []
    parsed: list[PreSendIssue] = []
    for item in raw_issues[:5]:
        if not isinstance(item, dict):
            continue
        msg = str(item.get("message") or "").strip()
        if not msg:
            continue
        sev = str(item.get("severity") or "MEDIUM").upper()
        if sev not in ("HIGH", "MEDIUM", "LOW"):
            sev = "MEDIUM"
        parsed.append(
            PreSendIssue(
                type=str(item.get("type") or "CLARITY").upper(),
                severity=sev,  # type: ignore[arg-type]
                message=msg,
                suggestion=str(item.get("suggestion") or "").strip(),
            )
        )
    return parsed


def _merge_issues(det: list[PreSendIssue], llm_issues: list[PreSendIssue]) -> list[PreSendIssue]:
    merged = list(llm_issues)
    existing_types = {i.type for i in merged}
    for d in det:
        if d.type not in existing_types:
            merged.insert(0, d)
    return merged[:5]


def _parse_todos(raw_todos: Any, valid_ids: dict[int, BriefingMailInput]) -> list[BriefingTodoItem]:
    if not isinstance(raw_todos, list):
        return []
    items: list[BriefingTodoItem] = []
    for row in raw_todos[:8]:
        if not isinstance(row, dict):
            continue
        title = str(row.get("title") or "").strip()
        if not title:
            continue
        mail_id_raw = row.get("mailItemId")
        matched_mail: BriefingMailInput | None = None
        if isinstance(mail_id_raw, int) and mail_id_raw in valid_ids:
            matched_mail = valid_ids[mail_id_raw]
        prio = str(row.get("priority") or (matched_mail.priority if matched_mail else "NORMAL")).upper()
        if prio not in ("URGENT", "HIGH", "NORMAL", "LOW"):
            prio = "NORMAL"
        items.append(
            BriefingTodoItem(
                title=title,
                deadline=_opt_str(row.get("deadline")),
                priority=prio,
                mailItemId=matched_mail.mail_item_id if matched_mail else None,
                subject=matched_mail.subject if matched_mail else None,
            )
        )
    return items


def _briefing_fallback(
    mails: list[BriefingMailInput],
    unread_count: int,
    rules: RuleEngine,
) -> tuple[str, list[str], list[BriefingTodoItem]]:
    urgent_count = sum(1 for m in mails if m.priority in ("URGENT", "HIGH"))
    overview = f"近期共 {len(mails)} 封收件箱邮件，其中未读 {unread_count} 封、高优/紧急 {urgent_count} 封。"
    highlights: list[str] = []
    todos: list[BriefingTodoItem] = []

    ordered = sorted(mails, key=lambda m: (m.read, m.priority not in ("URGENT", "HIGH")))
    for m in ordered[:5]:
        summary_line = m.summary[0] if m.summary else (m.snippet or m.subject)
        highlights.append(f"【{m.subject}】（{m.sender_email}）：{summary_line[:70]}")

    for m in ordered:
        text = " ".join(m.summary) if m.summary else m.snippet
        actions = rules._extract_action_items(text)
        if not m.read or m.priority in ("URGENT", "HIGH") or actions:
            title = actions[0] if actions else f"查看并处理：{m.subject}"
            todos.append(
                BriefingTodoItem(
                    title=title[:80],
                    deadline=None,
                    priority=m.priority if m.priority in ("URGENT", "HIGH", "NORMAL", "LOW") else "NORMAL",
                    mailItemId=m.mail_item_id,
                    subject=m.subject,
                )
            )
        if len(todos) >= 6:
            break
    return overview, highlights, todos


def _opt_str(val: Any) -> str | None:
    if val is None:
        return None
    text = str(val).strip()
    return None if not text or text.lower() == "null" else text
