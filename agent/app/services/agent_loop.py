from __future__ import annotations

from app.llm.provider import LlmProvider, llm_provider
from app.schemas.agent import AgentStep, AgentTaskRequest, AgentTaskResponse
from app.services.rule_engine import RuleEngine
from app.tools.backend_tools import BackendToolClient, to_mail_context


class SmartMailAgent:
    def __init__(self, llm: LlmProvider | None = None) -> None:
        self.tools = BackendToolClient()
        self.rules = RuleEngine()
        self.llm = llm or llm_provider

    def run(self, request: AgentTaskRequest) -> AgentTaskResponse:
        steps: list[AgentStep] = [
            AgentStep(name="plan", detail=f"准备执行 {request.task} 任务"),
            AgentStep(name="tool:get_mail", detail="通过后端 internal API 获取邮件上下文"),
        ]
        mail_result = self.tools.get_mail(request.mail_id, request.user_id)
        if not mail_result.ok or mail_result.data is None:
            steps.append(AgentStep(name="error", detail=mail_result.error or "无法获取邮件"))
            return AgentTaskResponse(task=request.task, status="FAILED", result={"message": "无法获取邮件"}, steps=steps)

        mail = to_mail_context(mail_result.data)
        creds = self.llm.credentials(request.plugin_config)
        used_llm = False

        if request.task == "summary":
            llm_analysis = self.llm.analyze_mail(
                subject=mail.subject,
                content=mail.content_text,
                sender=mail.sender_email,
                categories=["Other"],
                plugin_config=request.plugin_config,
            )
            if llm_analysis is not None:
                used_llm = True
                result = {
                    "subject": mail.subject,
                    "summary": llm_analysis["summary"],
                    "actionItems": self.rules._extract_action_items(mail.content_text),
                }
            else:
                result = self.rules.summarize(mail)
            result_type = "SUMMARY"
        elif request.task == "reply_draft":
            llm_draft = self.llm.draft_reply(
                subject=mail.subject,
                content=mail.content_text,
                sender=mail.sender_email,
                plugin_config=request.plugin_config,
            )
            if llm_draft:
                used_llm = True
                result = {"draft": llm_draft}
            else:
                result = self.rules.draft_reply(mail)
            result_type = "REPLY_DRAFT"
        else:
            llm_analysis = self.llm.analyze_mail(
                subject=mail.subject,
                content=mail.content_text,
                sender=mail.sender_email,
                categories=["Other"],
                plugin_config=request.plugin_config,
            )
            if llm_analysis is not None:
                used_llm = True
                result = {
                    "priority": llm_analysis["priority"],
                    "labels": [llm_analysis["category"] or "Other"],
                    "spam": llm_analysis["junk"],
                    "riskHints": llm_analysis["riskHints"],
                    "summary": llm_analysis["summary"],
                    "priorityScore": llm_analysis["priorityScore"],
                    "riskLevel": llm_analysis["riskLevel"],
                }
            else:
                result = self.rules.analyze(mail)
            result_type = "ANALYZE"
            priority = result.get("priority")
            if isinstance(priority, str):
                priority_result = self.tools.set_priority(mail.mail_id, mail.user_id, priority)
                steps.append(
                    AgentStep(
                        name="tool:set_priority",
                        detail="已请求后端更新邮件优先级" if priority_result.ok else priority_result.error or "优先级更新失败",
                    )
                )

        if used_llm and creds is not None:
            result["mode"] = "llm"
            result["provider"] = creds.provider
            result["model"] = creds.model
            result["fallbackReason"] = None
        else:
            result["mode"] = "rules-fallback"
            result["provider"] = "RULES"
            result["model"] = "deterministic-rules-v2"
            result["fallbackReason"] = (self.llm.get_last_error() or "大模型调用失败") if creds is not None else "未配置 API Key"

        steps.append(AgentStep(name="reason", detail="使用 LLM 生成结构化结果" if used_llm else f"使用规则引擎生成结果（{result['fallbackReason']}）"))
        save_result = self.tools.save_ai_result(mail.mail_id, mail.user_id, result_type, result)
        steps.append(AgentStep(name="tool:save_ai_result", detail="AI 结果已写回后端" if save_result.ok else save_result.error or "AI 结果写回失败"))
        return AgentTaskResponse(task=request.task, status="SUCCESS", result=result, steps=steps)
