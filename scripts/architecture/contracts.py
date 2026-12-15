"""Run from repo root after Maven, or use --run for fresh Surefire reports."""
import csv
from datetime import datetime
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from shutil import which

root = Path(__file__).resolve().parents[2]
backend = root / "backend"
names = "McpEndpointTest AgentSendFlowTest AgentApprovalFlowTest AgentTriggerApiTest AgentKeyApiIntegrationTest SqliteCredentialBoundaryTest".split()
start = time.time()
if "--run" in sys.argv:
    subprocess.run([which("mvn"), "-Dtest=" + ",".join(names), "test"], cwd=backend, check=True)
rows = []
for name in names:
    path, = (backend / "target/surefire-reports").glob("TEST-*." + name + ".xml")
    if "--run" in sys.argv and path.stat().st_mtime < start:
        raise RuntimeError("Stale report: " + name)
    suite = ET.parse(path).getroot()
    cases = suite.findall("testcase")
    assert len(cases) == int(suite.attrib["tests"]) > 0
    for case in cases:
        state = next((s for s in ("failure", "error", "skipped") if case.find(s) is not None), "passed")
        rows.append([name, case.attrib["name"], state, datetime.fromtimestamp(path.stat().st_mtime).astimezone().isoformat()])
out = root / "docs/report/architecture/data/contracts.csv"
out.parent.mkdir(parents=True, exist_ok=True)
with out.open("w", encoding="utf-8", newline="") as f:
    writer = csv.writer(f, lineterminator="\n")
    writer.writerow(["suite", "case", "state", "report_mtime"])
    writer.writerows(rows)
print(len(rows), "test cases")
