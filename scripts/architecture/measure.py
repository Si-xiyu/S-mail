"""Offline paired experiments. No account, network, or existing database required."""
import csv
import hashlib
import json
import platform
import random
import re
import sqlite3
import subprocess
import sys
from pathlib import Path
from statistics import median
from time import perf_counter_ns
from types import SimpleNamespace

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs/report/architecture/data"
OUT.mkdir(parents=True, exist_ok=True)
sys.path.insert(0, str(ROOT / "agent"))
from app.services.analysis_provider import AnalysisRequest, RulesAnalysisProvider
import pydantic

SEED = 1213
SRC = ROOT / "backend/src/main"
DDL = SRC / "resources/db/sqlite/01_schema.sql"
MAPPER = SRC / "java/com/smartmail/analysis/mapper/AiAnalysisTaskMapper.java"


def save(name, rows):
    with (OUT / (name + ".csv")).open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=rows[0], lineterminator="\n")
        w.writeheader()
        w.writerows(rows)


class Stub:
    last_total_tokens = 0
    fail = False

    def credentials(self, config):
        return SimpleNamespace(provider="stub", model="fixture")

    def get_last_error(self):
        return "injected-empty-result"

    def analyze_mail(self, **kwargs):
        if self.fail:
            return None
        return dict(summary=["fixture"], category=kwargs["categories"][0], junk=False,
                    priority="NORMAL", priorityScore=50, riskLevel="LOW", riskHints=[])


def agent():
    stub = Stub()
    provider = RulesAnalysisProvider(llm=stub)
    prompts = ["请确认项目进度", "周一会议通知", "紧急审批", "本周简报", "免费优惠促销折扣",
               "课程作业提交", "Invoice attached", "Project meeting", "Urgent deadline",
               "Lunch tomorrow", "Weekly newsletter", "Travel itinerary",
               "文件已归档", "版本发布", "请核对预算", "账户通知", "Team review",
               "Conference update", "New offer", "Schedule change"]
    rows, signals = [], []
    order = list(range(200))
    random.Random(SEED).shuffle(order)
    for i, rank in enumerate(order):
        req = AnalysisRequest(taskId=i, userId=1, mailItemId=i, userCategories=["工作", "其他"],
                              mail=dict(subject=prompts[i % 20], content=f"Reference {i}",
                                        sender="demo@example.invalid"))
        for pct in (0, 10, 25, 50, 75, 100):
            stub.fail = rank < pct * 2
            for fallback in (0, 1):
                result = provider.analyze(req) if fallback else provider._analyze_with_llm(req)
                ok = bool(result and result.status == "SUCCEEDED" and result.summary
                          and result.category and result.priority and result.risk_level)
                used = bool(result and result.model_info.fallback_used)
                assert ok == (not stub.fail or bool(fallback)) and used == (stub.fail and fallback)
                rows.append(dict(id=i, failure_pct=pct, injected=int(stub.fail),
                                 fallback=fallback, valid=int(ok), rules=int(used)))
        if i < 20:
            for key in ("none", "frequentSender", "repliedSender", "directToUser",
                        "recentJunkSender", "combined"):
                req.behavior_signals = ({} if key == "none" else
                                        dict(frequentSender=True, repliedSender=True, directToUser=True)
                                        if key == "combined" else {key: True})
                r = provider.analyze(req)  # 100% empty model results
                assert r.model_info.fallback_used
                signals.append(dict(id=i, subject=req.mail.subject, signal=key,
                                    score=r.priority_score, priority=r.priority, junk=int(r.junk)))
    save("fallback", rows)
    save("signals", signals)


def database():
    sqls = re.findall(r'@Select\("""(.*?)"""\)', MAPPER.read_text("utf-8"), re.S)
    queries = dict(zip(["pending", "mail", "item"],
                       [re.sub(r"#\{\w+\}", "?", q.strip()) for q in sqls], strict=True))
    indexes = {"pending": "idx_analysis_task_pending", "item": "idx_analysis_task_item",
               "mail": "idx_analysis_task_mail_user"}
    queries["pending20"] = queries["pending"]
    rng = random.Random(SEED)
    times, plans, writes = [], [], []
    for n in (1000, 10000, 100000):
        data = [(i, i, i % 10, "PENDING" if i % 20 == 0 else "SUCCEEDED",
                 f"2026-01-{1+i//86400:02} {i//3600%24:02}:{i//60%60:02}:{i%60:02}")
                for i in range(n)]
        dbs = {}
        for variant in ["full", *indexes]:
            db = dbs[variant] = sqlite3.connect(":memory:")
            db.executescript(DDL.read_text("utf-8"))
            if variant != "full":
                db.execute("DROP INDEX " + indexes[variant])
            insert = """INSERT INTO ai_analysis_task(item_id,mail_id,user_id,status,created_at,updated_at)
                        VALUES (?1,?2,?3,?4,?5,?5)"""
            db.executemany(insert, data)
            db.commit()
            db.execute("ANALYZE")
        for name, q in queries.items():
            pair = ["full", "pending" if name == "pending20" else name]
            for trial in range(-5, 60):
                i = rng.randrange(n)
                args = {"pending": (5,), "pending20": (20,)}.get(name, (i, i % 10))
                rng.shuffle(pair)
                results = []
                for v in pair:
                    db = dbs[v]
                    if trial == -5:
                        plan = db.execute("EXPLAIN QUERY PLAN " + q, args).fetchall()
                        plans.append(dict(n=n, query=name, variant=v, plan=" / ".join(p[-1] for p in plan)))
                    start = perf_counter_ns()
                    result = db.execute(q, args).fetchall()
                    us = (perf_counter_ns() - start) / 1000
                    results.append(result)
                    if trial >= 0:
                        times.append(dict(n=n, query=name, trial=trial, variant=v,
                                          param=args[0], rows=len(result), us=us))
                assert results[0] == results[1] and len(results[0]) == (args[0] if name.startswith("pending") else 1)
        for trial in range(-3, 30):
            pair = ["full", "pending"]
            rng.shuffle(pair)
            for v in pair:
                db = dbs[v]
                db.execute("BEGIN")
                start = perf_counter_ns()
                db.executemany(insert, data[:500])
                us = (perf_counter_ns() - start) / 1000
                db.rollback()
                if trial >= 0:
                    writes.append(dict(n=n, trial=trial, variant=v, us=us))
        for db in dbs.values():
            db.close()
    save("plans", plans)
    save("queries", times)
    save("writes", writes)
    stats = []
    for name in [*queries, "insert500"]:
        source = writes if name == "insert500" else times
        for n in (1000, 10000, 100000):
            group = [r for r in source if r["n"] == n and r.get("query", name) == name]
            a, b = [[r["us"] for r in group if (r["variant"] == "full") == full]
                    for full in (True, False)]
            def ratio(ids):
                return median(b[i] for i in ids) / median(a[i] for i in ids)
            boots = sorted(ratio(rng.choices(range(len(a)), k=len(a))) for _ in range(2000))
            stats.append(dict(query=name, n=n, pairs=len(a), full_us=median(a), removed_us=median(b),
                              full_p95=sorted(a)[-1-len(a)//20], removed_p95=sorted(b)[-1-len(b)//20],
                              ratio=ratio(range(len(a))), low=boots[49], high=boots[1949]))
    save("summary", stats)


if __name__ == "__main__":
    agent()
    database()
    files = [DDL, MAPPER, *(ROOT / "agent/app/services" / f for f in
                           ("rule_engine.py", "analysis_provider.py")), Path(__file__).resolve()]
    env = dict(seed=SEED, python=sys.version, sqlite=sqlite3.sqlite_version, os=platform.platform(),
               cpu=platform.processor(), pydantic=pydantic.__version__,
               revision=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
               sha256={p.relative_to(ROOT).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in files})
    (OUT / "environment.json").write_bytes((json.dumps(env, indent=2) + "\n").encode())
