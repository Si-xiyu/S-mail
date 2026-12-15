"""Measure prompt text offline, intercepting the provider before HTTP."""
from unittest.mock import patch
import tiktoken
from measure import save
from app.llm.provider import LlmProvider

enc = tiktoken.get_encoding("cl100k_base")
provider = LlmProvider()
rows = []
for lang, fragment in [("ZH", "本周完成收件箱联调，请在周五前确认附件并反馈审批意见。\n"),
                       ("EN", "Inbox integration is ready. Please review the attachment by Friday.\n")]:
    for length in (500, 2000, 4000, 6000, 8000, 12000):
        content = (fragment * (1 + length // len(fragment)))[:length]
        for task, call in [
            ("analysis", lambda: provider.analyze_mail(subject="Review", content=content,
                                                       sender="demo@example.invalid", categories=["工作", "其他"])),
            ("reply", lambda: provider.draft_reply(subject="Review", content=content, sender="demo@example.invalid")),
            ("qa", lambda: provider.answer(system="Answer with evidence.", question="When?", context=content)),
        ]:
            def count():
                with patch.object(provider, "complete", return_value=None) as mock:
                    call()
                return sum(len(enc.encode(m["content"])) for m in mock.call_args.args[0])
            actual = count()
            with patch("app.llm.provider._clip", side_effect=lambda s, limit: s):
                raw = count()
            rows.append(dict(language=lang, chars=length, task=task, clipped=actual,
                             unbounded=raw, saved_pct=round(100 * (1 - actual / raw), 2)))
save("tokens", rows)
