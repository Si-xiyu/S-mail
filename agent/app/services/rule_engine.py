from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Any

from app.schemas.agent import AnalysisCategory, AnalysisResponse, MailContext, ModelInfo

CJK_PATTERN = re.compile(r"[\u4e00-\u9fff]")


def contains_cjk(text: str) -> bool:
    return bool(CJK_PATTERN.search(text or ""))


@dataclass(frozen=True)
class AnalysisResult:
    summary: list[str]
    category: AnalysisCategory | str
    junk: bool
    priority: str
    priority_score: int
    risk_level: str
    risk_hints: list[str]


class RuleEngine:
    """Deterministic bilingual (Chinese / English) mail triage rules.

    Used directly when no LLM is configured and as the fallback whenever the LLM
    provider fails, so every Agent capability stays available offline.
    """

    urgent_words = (
        "urgent", "asap", "immediately", "deadline", "due today", "due tomorrow", "action required",
        "last chance", "final notice", "important",
        "紧急", "尽快", "截止", "今天之内", "今天下班前", "明天", "立即处理", "马上", "务必", "加急", "重要",
    )
    spam_words = (
        "winner", "prize", "lottery", "free money", "cash bonus", "guaranteed", "limited offer", "act now",
        "click here", "unsubscribe", "promotion", "promotional", "discount", "coupon", "casino", "loan",
        "invoice attached",
        "中奖", "抽奖", "优惠", "促销", "折扣", "返现", "退订", "贷款", "免费领", "限时", "红包", "博彩", "特价",
        "秒杀", "代开发票", "低息",
    )
    phishing_phrases = (
        "verify your account", "verification code", "reset your password", "password expires",
        "confirm your identity", "bank transfer", "wire transfer", "urgent click", "login immediately",
        "account suspended", "security alert",
        "验证码", "重置密码", "密码过期", "账号冻结", "账户冻结", "账户异常", "账号异常", "转账", "汇款",
        "点击链接", "立即登录", "身份验证", "安全警告", "银行卡",
    )
    meeting_words = (
        "meeting", "invite", "agenda", "minutes", "schedule", "call", "review",
        "会议", "议程", "邀请", "评审", "答辩", "例会", "讨论", "汇报", "开会",
    )
    work_words = (
        "project", "task", "deliverable", "report", "approval", "contract", "invoice",
        "项目", "作业", "课程", "实训", "报告", "审批", "任务", "进度", "合同", "提交", "需求",
    )
    category_aliases: dict[str, tuple[str, ...]] = {
        "课程": ("课程", "作业", "实训", "老师", "答辩", "考试", "课堂", "course", "homework", "assignment", "class"),
        "course": ("课程", "作业", "实训", "老师", "course", "homework", "assignment", "class"),
        "项目": ("项目", "进度", "需求", "开发", "里程碑", "迭代", "project", "milestone", "sprint"),
        "project": ("项目", "进度", "需求", "project", "milestone", "sprint", "deliverable"),
        "会议": ("会议", "议程", "例会", "评审", "开会", "meeting", "agenda", "invite"),
        "meeting": ("会议", "议程", "meeting", "agenda", "invite", "schedule"),
        "work": ("project", "report", "approval", "task", "contract", "项目", "工作", "审批", "报告"),
        "工作": ("工作", "项目", "审批", "报告", "任务", "work", "project", "report"),
        "finance": ("invoice", "payment", "budget", "报销", "发票", "预算", "付款"),
        "财务": ("报销", "发票", "预算", "付款", "invoice", "payment", "budget"),
    }
    action_words = (
        "please", "need", "required", "submit", "prepare", "complete", "reply", "review",
        "请", "需要", "务必", "提交", "准备", "完成", "回复", "确认",
    )
    url_pattern = re.compile(r"https?://|www\.", re.IGNORECASE)
    sender_pattern = re.compile(r"^[^@\s]+@([^@\s]+)$")

    # ----------------------------------------------------------------- tasks
    def summarize(self, mail: MailContext) -> dict[str, Any]:
        return {
            "subject": mail.subject,
            "summary": self._summary(mail.subject, mail.content_text),
            "actionItems": self._extract_action_items(mail.content_text),
        }

    def draft_reply(self, mail: MailContext) -> dict[str, str]:
        return {"draft": self.reply_text(mail.subject, mail.content_text, mail.sender_email)}

    def reply_text(self, subject: str, content: str, sender: str) -> str:
        sender_name = sender.split("@")[0] if sender else ""
        actions = self._extract_action_items(content)
        if contains_cjk(f"{subject}{content}"):
            lines = [f"{sender_name or '您'}，您好：", "", f"来信“{subject}”已收到，感谢告知。"]
            if actions:
                lines.append("关于邮件中提到的事项：")
                lines.extend(f"{index}. {item.rstrip('。')}，我会按时处理并及时反馈。" for index, item in enumerate(actions[:3], 1))
            else:
                lines.append("我会尽快查看相关内容，如有问题再与您沟通。")
            lines.extend(["", "祝好！"])
            return "\n".join(lines)
        lines = [f"Hi {sender_name or 'there'},", "", f'Thanks for your email about "{subject}".']
        if actions:
            lines.append("Regarding the items you mentioned:")
            lines.extend(f"{index}. {item.rstrip('.')} - I will take care of this." for index, item in enumerate(actions[:3], 1))
        else:
            lines.append("I will review the details and get back to you soon.")
        lines.extend(["", "Best regards,"])
        return "\n".join(lines)

    def analyze(self, mail: MailContext) -> dict[str, Any]:
        text = f"{mail.subject}\n{mail.content_text}"
        result = self.analyze_mail(
            subject=mail.subject,
            content=mail.content_text,
            sender=mail.sender_email,
            user_categories=[],
            behavior_signals={},
        )
        return {
            "priority": result.priority,
            "labels": [self._category_name(result.category)],
            "spam": result.junk,
            "riskHints": result.risk_hints,
            "summary": result.summary,
            "priorityScore": result.priority_score,
            "riskLevel": result.risk_level,
            "textLength": len(text),
        }

    def analyze_mail(
        self,
        *,
        subject: str,
        content: str,
        sender: str,
        user_categories: list[Any],
        behavior_signals: dict[str, Any],
    ) -> AnalysisResult:
        text = f"{subject}\n{content}".strip()
        lower_text = text.lower()
        categories = self.category_options(user_categories)
        risk_hints = self._risk_hints(lower_text, sender)
        junk = self._is_junk(lower_text, behavior_signals, sender)
        category = self.choose_category(lower_text, categories, junk)
        score = self._priority_score(lower_text, behavior_signals, junk, sender)
        return AnalysisResult(
            summary=self._summary(subject, content),
            category=category,
            junk=junk,
            priority=self.priority_from_score(score),
            priority_score=score,
            risk_level=self._risk_level(risk_hints, junk),
            risk_hints=risk_hints,
        )

    def analysis_response(
        self,
        *,
        subject: str,
        content: str,
        sender: str,
        user_categories: list[Any],
        behavior_signals: dict[str, Any],
        model_info: ModelInfo,
    ) -> AnalysisResponse:
        result = self.analyze_mail(
            subject=subject,
            content=content,
            sender=sender,
            user_categories=user_categories,
            behavior_signals=behavior_signals,
        )
        return AnalysisResponse(
            status="SUCCEEDED",
            summary=result.summary,
            category=result.category,
            junk=result.junk,
            priority=result.priority,
            priorityScore=result.priority_score,
            riskLevel=result.risk_level,
            riskHints=result.risk_hints,
            modelInfo=model_info,
        )

    # --------------------------------------------------------------- helpers
    def _summary(self, subject: str, content: str) -> list[str]:
        candidates = self.split_sentences(content)
        if subject.strip():
            candidates.insert(0, subject.strip())
        bullets: list[str] = []
        for item in candidates:
            clean = self._shorten(item)
            if clean and clean not in bullets:
                bullets.append(clean)
            if len(bullets) == 3:
                break
        return bullets or ["No substantive mail content provided."]

    def split_sentences(self, text: str) -> list[str]:
        cleaned = re.sub(r"[ \t\r\f\v]+", " ", text or "").strip()
        if not cleaned:
            return []
        parts = re.split(r"(?<=[.!?])\s+|[;\n；。！？]+", cleaned)
        return [part.strip(" -\t") for part in parts if part.strip(" -\t")]

    # Kept for backwards compatibility with earlier callers.
    _split_sentences = split_sentences

    def _shorten(self, text: str, limit: int = 120) -> str:
        clean = re.sub(r"\s+", " ", text).strip()
        if len(clean) <= limit:
            return clean
        return clean[: limit - 3].rstrip() + "..."

    def _extract_action_items(self, text: str) -> list[str]:
        return [
            sentence
            for sentence in self.split_sentences(text)
            if any(word in sentence.lower() for word in self.action_words)
        ][:5]

    def category_options(self, user_categories: list[Any]) -> list[AnalysisCategory]:
        categories: list[AnalysisCategory] = []
        for category in user_categories:
            if isinstance(category, str):
                name = category.strip()
                category_id = None
            elif isinstance(category, dict):
                raw = category.get("name") or category.get("label") or category.get("category")
                name = str(raw).strip() if raw is not None else ""
                category_id = category.get("id")
            else:
                name = str(category).strip()
                category_id = None
            if name:
                categories.append(AnalysisCategory(id=category_id, name=name))
        return categories

    def choose_category(self, text: str, categories: list[AnalysisCategory], junk: bool) -> AnalysisCategory:
        if junk:
            junk_category = self._find_category(categories, ("junk", "spam", "垃圾"))
            if junk_category:
                return junk_category
        selectable = [c for c in categories if not self._is_system_category(c.name)]
        for category in selectable:
            lowered = category.name.lower()
            min_len = 2 if contains_cjk(lowered) else 3
            words = [part for part in re.split(r"[\s_\-/]+", lowered) if len(part) >= min_len]
            if words and any(word in text for word in words):
                return category
        best: tuple[int, AnalysisCategory | None] = (0, None)
        for category in selectable:
            aliases: set[str] = set()
            lowered = category.name.lower()
            for key, words in self.category_aliases.items():
                if key in lowered:
                    aliases.update(words)
            hits = sum(1 for word in aliases if word in text)
            if hits > best[0]:
                best = (hits, category)
        if best[1] is not None:
            return best[1]
        if self._find_terms(text, self.meeting_words):
            return self._find_category(selectable, ("meeting", "calendar", "work", "会议")) or self._default_category(categories)
        if self._find_terms(text, self.work_words):
            return self._find_category(selectable, ("work", "project", "business", "项目", "工作", "课程")) or self._default_category(categories)
        return self._default_category(categories)

    def _is_system_category(self, name: str) -> bool:
        lowered = name.lower()
        return lowered in {"other", "junk mail", "junk", "spam"}

    def _is_junk(self, text: str, behavior_signals: dict[str, Any], sender: str = "") -> bool:
        spam_hits = sum(1 for word in self.spam_words if word in text)
        phishing_hits = sum(1 for phrase in self.phishing_phrases if phrase in text)
        repeated_promo = (
            len(re.findall(r"\b(free|sale|offer|discount|deal|promo)\b", text))
            + len(re.findall(r"免费|特价|优惠|折扣|促销|秒杀", text))
        ) >= 3
        recent_junk_sender = self._signal(behavior_signals, sender, ("recentJunkSender", "recent_junk_sender"), ("recentMarkedJunkSenders",))
        return recent_junk_sender or spam_hits >= 2 or phishing_hits >= 2 or (spam_hits >= 1 and repeated_promo)

    def _priority_score(self, text: str, behavior_signals: dict[str, Any], junk: bool, sender: str = "") -> int:
        score = 50
        score += 18 if self._find_terms(text, self.urgent_words) else 0
        score += 10 if self._find_terms(text, self.meeting_words) else 0
        score += 8 if self._find_terms(text, self.work_words) else 0
        score += 12 if self._signal(behavior_signals, sender, ("frequentSender", "frequent_sender"), ("frequentSenders",)) else 0
        score += 10 if self._signal(behavior_signals, sender, ("repliedSender", "replied_sender"), ("recentRepliedSenders",)) else 0
        score += 8 if self._signal(behavior_signals, sender, ("directToUser", "direct_to_user"), ()) else 0
        score -= 35 if self._signal(behavior_signals, sender, ("recentJunkSender", "recent_junk_sender"), ("recentMarkedJunkSenders",)) else 0
        score -= 30 if junk else 0
        return max(0, min(100, score))

    def priority_from_score(self, score: int) -> str:
        if score >= 90:
            return "URGENT"
        if score >= 70:
            return "HIGH"
        if score >= 40:
            return "NORMAL"
        return "LOW"

    def _risk_hints(self, text: str, sender: str = "") -> list[str]:
        hints: list[str] = []
        if self.url_pattern.search(text):
            hints.append("正文包含外部链接，打开前请核实链接域名。")
        sender_hint = self._sender_risk_hint(sender)
        if sender_hint:
            hints.append(sender_hint)
        risk_terms = {
            ("prize", "中奖", "抽奖"): "出现中奖/抽奖类诱导措辞。",
            ("loan", "贷款", "低息"): "出现贷款/金融推销措辞。",
            ("transfer", "转账", "汇款", "银行卡"): "涉及转账或付款，请通过其他渠道核实。",
            ("password", "密码"): "涉及密码相关内容，切勿在邮件中提供密码。",
            ("verification code", "验证码"): "涉及验证码，切勿向他人透露。",
            ("urgent click", "点击链接", "立即登录"): "包含催促点击或登录的措辞。",
        }
        for terms, hint in risk_terms.items():
            if any(term in text for term in terms) and hint not in hints:
                hints.append(hint)
        if self._find_terms(text, self.phishing_phrases):
            hints.append("疑似钓鱼：要求验证账户或身份信息。")
        if self._find_terms(text, self.spam_words):
            hints.append("包含广告或促销内容。")
        return hints

    def _sender_risk_hint(self, sender: str) -> str | None:
        if not sender:
            return None
        lowered = sender.lower()
        match = self.sender_pattern.match(lowered)
        domain = match.group(1) if match else lowered
        if domain.endswith("smartmail.local"):
            return None
        suspicious_parts = ("secure", "verify", "notice", "support", "account", "billing")
        suspicious_tlds = (".zip", ".top", ".xyz", ".click", ".loan")
        if any(part in domain for part in suspicious_parts) or domain.endswith(suspicious_tlds):
            return "发件人域名可疑，请核实发件人身份。"
        return None

    def _risk_level(self, hints: list[str], junk: bool) -> str:
        if junk or len(hints) >= 3:
            return "HIGH"
        if hints:
            return "MEDIUM"
        return "LOW"

    def _find_terms(self, text: str, terms: tuple[str, ...]) -> bool:
        return any(term in text for term in terms)

    def _find_category(self, categories: list[AnalysisCategory], terms: tuple[str, ...]) -> AnalysisCategory | None:
        for category in categories:
            lower_category = category.name.lower()
            if any(term in lower_category for term in terms):
                return category
        return None

    def _default_category(self, categories: list[AnalysisCategory]) -> AnalysisCategory:
        return self._find_category(categories, ("other", "其他")) or AnalysisCategory(name="Other")

    def _category_name(self, category: AnalysisCategory | str) -> str:
        if isinstance(category, AnalysisCategory):
            return category.name
        return category

    def _signal(
        self,
        signals: dict[str, Any],
        sender: str,
        flag_names: tuple[str, ...],
        list_names: tuple[str, ...],
    ) -> bool:
        if any(bool(signals.get(name)) and not isinstance(signals.get(name), list) for name in flag_names):
            return True
        sender = (sender or "").strip().lower()
        if not sender:
            return False
        for name in list_names:
            values = signals.get(name) or []
            if isinstance(values, list) and sender in {str(value).strip().lower() for value in values}:
                return True
        return False
