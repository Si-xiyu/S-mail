"""Deterministic transport fixtures, including HTTP success with unusable data."""
import json
from types import SimpleNamespace
from unittest.mock import patch
import httpx
from measure import AnalysisRequest, RulesAnalysisProvider, save
from app.llm.provider import LlmProvider

ok = json.dumps(dict(summary=["Review"], category="Work", junk=False, priority="NORMAL",
                     priorityScore=50, riskLevel="LOW", riskHints=[]))
rows = []
for label, status, body in [("valid", 200, ok), ("invalid_json", 200, "invalid"),
                            ("empty", 200, ""), ("limited", 429, ""), ("server", 503, ""),
                            ("timeout", 0, "")]:
    llm = LlmProvider()
    provider = RulesAnalysisProvider(llm=llm)
    req = AnalysisRequest(taskId=1, userId=1, mailItemId=1, userCategories=["Work"],
                          mail=dict(subject="Review", content="Please confirm by Friday."))
    creds = SimpleNamespace(provider="fake", model="fixture", api_key="dummy", base_url="https://example.invalid")
    with patch.object(llm, "credentials", return_value=creds), patch("app.llm.provider.httpx.post") as post:
        if status:
            post.return_value = httpx.Response(status, request=httpx.Request("POST", creds.base_url),
                                               json={"choices": [{"message": {"content": body}}]})
        else:
            post.side_effect = httpx.ReadTimeout("fixture")
        result = provider.analyze(req)
        assert post.call_count == 1
        rows.append(dict(case=label, http=status or "timeout", http_ok=int(status == 200),
                         model_ok=int(result.model_info.mode == "llm"),
                         rules=int(result.model_info.fallback_used),
                         valid=int(result.status == "SUCCEEDED" and bool(result.summary and result.category
                                                                       and result.priority and result.risk_level))))
save("provider", rows)
