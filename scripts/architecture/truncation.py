"""Paired offline context-selection ablation for the SMail analysis prompt."""
import random
import re
from statistics import mean
from unittest.mock import patch

import tiktoken
from measure import save
from app.llm.provider import LlmProvider, _clip

LIMIT = 4000
SEED = 1213
METHODS = ("head", "tail", "bookends", "thirds", "random", "ranked", "full")
ENC = tiktoken.get_encoding("cl100k_base")
CUES = re.compile(r"截止|请|务必|确认|提交|\b(?:deadline|please|must|confirm|submit)\b", re.I)
TEXT = {
    "ZH": (
        ["本周整理了往来记录，项目组已把会议纪要存档。", "开发组正在核对版本差异，上次演示的截图保存在共享目录。",
         "附件包含历史数据和变更记录，可供后续讨论。", "上次会议讨论了收件箱布局和跨平台显示效果。"],
        "旧通知：请务必确认提交时间，截止日期已过。",
        "请确认工单 {id} 的截止时间为周五 17:30。", "工单 {id} 在周五 17:30 后不再受理。"),
    "EN": (
        ["The team filed the meeting notes and archived the previous release. ",
         "The attached change log includes the earlier design review. ",
         "We reviewed inbox layout and the mobile display last week. ",
         "The shared folder contains the discussion notes and sample reports. "],
        "Old notice: please confirm the deadline to submit the form.",
        "Please confirm the deadline for ticket {id}: Friday at 17:30.",
        "Ticket {id} closes on Friday at 17:30.")
}


def fixture(lang, blocks, rep, explicit):
    # Fixed-width units make every policy see exactly 4,000 source characters.
    rng = random.Random(f"{SEED}/{lang}/{blocks}/{rep}")
    fillers, stale, direct, indirect = TEXT[lang]
    fact = (direct if explicit else indirect).format(id=f"Q{rep:03d}")
    def unit(prefix):
        s = prefix
        while len(s) < 99:
            s += rng.choice(fillers)
        return s[:99] + "\n"
    background = [unit(stale if rng.random() < .25 else "") for _ in range(blocks)]
    target = unit(fact)
    locations = [rng.randrange(i*blocks//5, (i+1)*blocks//5) for i in range(5)]
    pool = list(range(10, blocks-10))
    rng.shuffle(pool)
    return background, target, fact, locations, pool


def select(method, units, pool):
    n = len(units)
    text = "".join(units)
    if method == "full":
        return text
    if method == "head":
        return _clip(text, LIMIT)
    if method == "tail":
        return "..." + text[-LIMIT:]
    if method == "bookends":
        return text[:2000] + "..." + text[-2000:]
    if method == "thirds":
        mid = len(text)//2
        return text[:1300] + "..." + text[mid-700:mid+700] + "..." + text[-1300:]
    if method not in ("random", "ranked"):
        raise ValueError(method)
    # Paired control: retain the same ends, vary only the ranking of the middle.
    order = pool if method == "random" else sorted(pool, key=lambda i: -len(CUES.findall(units[i])))
    ids = [*range(10), *sorted(order[:20]), *range(n-10, n)]
    assert len(set(ids)) == 40
    return "".join(("..." if j and ids[j-1]+1 < i else "") + units[i] for j, i in enumerate(ids))


def prompt():
    # Extract the system and user text before HTTP, varying only the body.
    provider = LlmProvider()
    with patch.object(provider, "complete", return_value=None) as mock:
        provider.analyze_mail(subject="Review", content="MARKER", sender="demo@example.invalid",
                              categories=["工作", "其他"])
    system, user = mock.call_args.args[0]
    assert user["content"].endswith("MARKER")
    return len(ENC.encode(system["content"])), user["content"][:-6]


def run():
    base, prefix = prompt()
    rows = []
    for lang in TEXT:
        for n in (60, 120, 240):
            for rep in range(20):
                for explicit in (0, 1):
                    background, target, fact, locations, pool = fixture(lang, n, rep, explicit)
                    for zone, at in enumerate(locations):
                        units = background.copy()
                        units[at] = target
                        assert "".join(units).count(fact) == 1
                        for method in METHODS:
                            chosen = select(method, units, pool)
                            assert len(chosen.replace("...", "")) == (n*100 if method == "full" else LIMIT)
                            rows.append(dict(lang=lang, chars=n*100, rep=rep, explicit=explicit,
                                             zone=zone+1, offset=at*100, method=method, hit=int(fact in chosen),
                                             tokens=base+len(ENC.encode(prefix+chosen))))
    assert len(rows) == 1200 * len(METHODS)
    save("truncation", rows)
    summary = []
    for method in METHODS:
        group = [r for r in rows if r["method"] == method]
        def rate(key, val):
            return round(100*mean(r["hit"] for r in group if r[key] == val), 2)
        summary.append(dict(method=method, cases=len(group), hits=sum(r["hit"] for r in group),
                            avg_tokens=round(mean(r["tokens"] for r in group), 1),
                            explicit_pct=rate("explicit", 1), implicit_pct=rate("explicit", 0),
                            **{f"zone{i}_pct": rate("zone", i) for i in range(1, 6)}))
    save("truncation_summary", summary)


if __name__ == "__main__":
    run()
