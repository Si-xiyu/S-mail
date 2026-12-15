"""Plot the archived observations. Only axes, legends and data labels are rendered."""
import csv
import os
from pathlib import Path

import matplotlib as mpl
mpl.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
from matplotlib import font_manager, ticker
from matplotlib.colors import ListedColormap
from PIL import Image, ImageOps

base = Path(__file__).resolve().parents[2] / "docs/report/architecture"
out = base / "figures"
out.mkdir(exist_ok=True)
if os.getenv("FONT_REGULAR"):
    font_manager.fontManager.addfont(os.environ["FONT_REGULAR"])
    family = font_manager.FontProperties(fname=os.environ["FONT_REGULAR"]).get_name()
else:
    family = "Microsoft YaHei"
font_manager.findfont(family, fallback_to_default=False)
mpl.rcParams.update({
    "font.family": family, "font.size": 11, "axes.labelsize": 12,
    "axes.spines.top": False, "axes.spines.right": False, "axes.axisbelow": True,
    "axes.edgecolor": "#536070", "axes.unicode_minus": False, "text.color": "#182536",
    "legend.frameon": False, "legend.fontsize": 10, "lines.linewidth": 2,
    "axes.grid": True, "axes.grid.axis": "y", "grid.color": "#e0e5eb",
    "svg.hashsalt": "smail", "svg.fonttype": "path",
})
blue, amber, green = "#2066a8", "#d65e16", "#008572"
styles = [("full", "保留索引", blue, "o"), ("removed", "移除索引", amber, "s")]
names = []


def read(name):
    with (base / "data" / (name + ".csv")).open(encoding="utf8") as f:
        return list(csv.DictReader(f))


def plot(size=(6.4, 4.2)):
    return plt.subplots(figsize=size, layout="constrained")


def save(name):
    names.append(name)
    fig.savefig(out / (name + ".png"), dpi=360, facecolor="white")
    svg = out / (name + ".svg")
    fig.savefig(svg, transparent=True, metadata={"Date": None})
    svg.write_bytes(b"\n".join(line.rstrip() for line in svg.read_bytes().splitlines()) + b"\n")
    plt.close(fig)


def percent(ax):
    ax.set_ylim(-3, 105)
    ax.set_yticks([0, 25, 50, 75, 100])
    ax.yaxis.set_major_formatter(ticker.PercentFormatter(100))


sizes = [1000, 10000, 100000]
stats = {(r["query"], int(r["n"])): r for r in read("summary")}
raw = read("queries")
tokens = read("tokens")
fig, ax = plot()
for key, label, color, _ in styles:
    values = sorted(float(r["us"])/1000 for r in raw if r["n"] == "100000"
                    and r["query"] == "pending" and (r["variant"] == "full") == (key == "full"))
    ax.ecdf(values, color=color, label=label)
ax.set(xscale="log", xlabel="查询耗时（ms）", ylabel="累积概率", ylim=(0, 1.03))
ax.yaxis.set_major_formatter(ticker.PercentFormatter(1))
ax.legend(loc="center")
save("01-ecdf")

fig, ax = plot()
for query, label, color, marker in [("pending", "每批 5 条", blue, "o"), ("pending20", "每批 20 条", amber, "s")]:
    for k, ls, tag in [("full_us", "-", "保留索引"), ("removed_us", "--", "移除索引")]:
        ax.plot(range(3), [float(stats[query, n][k])/1000 for n in sizes],
                ls=ls, marker=marker, color=color, label=f"{label} · {tag}")
ax.set(yscale="log", xlabel="任务总数", ylabel="查询耗时中位数（ms）")
ax.set_xticks(range(3), ["1,000", "10,000", "100,000"])
ax.legend(ncols=2, loc="lower center", bbox_to_anchor=(.5, 1))
save("02-batch")

fig, ax = plot()
for language, label, color, marker in [("ZH", "中文", blue, "o"), ("EN", "英文", amber, "s")]:
    rows = [r for r in tokens if r["task"] == "analysis" and r["language"] == language]
    for k, ls, tag in [("clipped", "-", "截断"), ("unbounded", "--", "不截断")]:
        ax.plot([int(r["chars"]) for r in rows], [int(r[k]) for r in rows],
                ls=ls, marker=marker, color=color, label=f"{label} · {tag}")
ax.set(xlabel="邮件正文长度（字符）", ylabel="分析输入 Token 数", ylim=(0, None))
ax.legend()
save("03-length")

fig, ax = plot()
for k, label, color, marker in styles:
    vals = [float(stats["pending", n][k+"_us"])/1000 for n in sizes]
    ax.plot(range(3), vals, color=color, marker=marker, label=label)
    for i, v in enumerate(vals):
        ax.annotate(f"{v:.3f}", (i, v), xytext=(0, -17 if k == "full" else 8),
                    textcoords="offset points", ha="center", color=color, fontsize=10)
ax.set(yscale="log", xlabel="任务总数", ylabel="查询耗时中位数（ms）")
ax.set_xticks(range(3), ["1,000", "10,000", "100,000"])
ax.margins(x=.1, y=.14)
ax.legend()
save("04-scale")

fig, ax = plot((7.1, 4.1))
for i, (q, label, c, m) in enumerate([("pending", "取待处理任务", blue, "o"),
                                      ("mail", "按邮件查询", amber, "s"), ("item", "按条目查询", green, "^")]):
    vals, low, high = [np.array([float(stats[q, n][k]) for n in sizes]) for k in ("ratio", "low", "high")]
    ax.errorbar(np.arange(3)+(i-1)*.19, vals, yerr=[vals-low, high-vals],
                fmt=m, color=c, capsize=4, label=label)
ax.set_xticks(range(3), ["1,000", "10,000", "100,000"])
ax.set(yscale="log", xlabel="任务总数", ylabel="中位耗时比（移除 / 保留，95% CI）")
ax.legend(loc="upper left")
ax.margins(x=.1, y=.12)
save("05-index")

fig, ax = plot()
writes = read("writes")
for i, (key, label, color, _) in enumerate(styles):
    groups = [[float(r["us"])/1000 for r in writes if int(r["n"]) == n
               and (r["variant"] == "full") == (key == "full")] for n in sizes]
    b = ax.boxplot(groups, positions=np.arange(3)+(i-.5)*.34, widths=.26, patch_artist=True,
                   medianprops={"color": color, "linewidth": 2}, boxprops={"edgecolor": color},
                   whiskerprops={"color": color}, capprops={"color": color},
                   flierprops={"markeredgecolor": color, "markersize": 4})
    for box in b["boxes"]:
        box.set_facecolor(color+"33")
    b["boxes"][0].set_label(label)
ax.set_xticks(range(3), ["1,000", "10,000", "100,000"])
ax.set(xlabel="初始任务数", ylabel="插入 500 条耗时（ms）")
ax.legend(ncols=2, loc="lower center", bbox_to_anchor=(.5, 1))
save("06-cost")

fig, ax = plot()
rows = read("fallback")
rates = sorted(set(int(r["failure_pct"]) for r in rows))
for enabled, label, color, marker in [("1", "启用规则回退", blue, "o"), ("0", "仅模型", amber, "s")]:
    vals = [100*np.mean([int(r["valid"]) for r in rows if int(r["failure_pct"]) == rate
                         and r["fallback"] == enabled]) for rate in rates]
    ax.plot(rates, vals, color=color, marker=marker, label=label)
percent(ax)
ax.set_xticks(rates)
ax.xaxis.set_major_formatter(ticker.PercentFormatter(100))
ax.set(xlabel="模型失败注入比例", ylabel="结构化结果返回率")
ax.legend(loc="center left")
save("07-fallback")

fig, ax = plot((6.6, 3.7))
cases = read("provider")
matrix = np.array([[int(r[k]) for k in ("http_ok", "model_ok", "rules", "valid")] for r in cases])
ax.grid(False)
ax.imshow(matrix, cmap=ListedColormap(["#edf1f5", blue]), vmin=0, vmax=1, aspect="auto")
for (y, x), v in np.ndenumerate(matrix):
    ax.text(x, y, "是" if v else "否", ha="center", va="center", color="white" if v else "#637185")
labels = dict(valid="有效响应", invalid_json="无效 JSON", empty="空内容", limited="429 限流",
              server="503 不可用", timeout="读取超时")
ax.set_yticks(range(len(cases)), [labels[r["case"]] for r in cases])
ax.set_xticks(range(4), ["HTTP 成功", "模型结果可用", "触发回退", "最终有结果"])
ax.tick_params(length=0, pad=8)
ax.spines[:].set_visible(False)
save("08-provider")

fig, ax = plot((7, 4.2))
rows = [r for r in tokens if r["chars"] == "12000"]
tasks = {"analysis": "分析", "reply": "拟回复", "qa": "问答"}
for i, (k, label, color) in enumerate([("unbounded", "不截断", "#a6b5c7"), ("clipped", "截断", blue)]):
    bars = ax.barh(np.arange(len(rows))+(i-.5)*.36, [int(r[k]) for r in rows], height=.34, color=color, label=label)
    ax.bar_label(bars, padding=4, fontsize=9)
ax.set_yticks(range(len(rows)), [("中文" if r["language"] == "ZH" else "英文")+" · "+tasks[r["task"]] for r in rows])
ax.invert_yaxis()
ax.grid(False)
ax.grid(axis="x")
ax.margins(x=.15)
ax.set_xlabel("输入 Token 数（正文 12,000 字符）")
ax.legend()
save("09-tokens")

fig, ax = plot((9.6, 3.6))
signals = read("signals")
keys = ["none", "frequentSender", "repliedSender", "directToUser", "recentJunkSender", "combined"]
matrix = np.array([[int(r["score"]) for r in signals if r["signal"] == key] for key in keys])
ax.grid(False)
im = ax.imshow(matrix, cmap="YlGnBu", vmin=0, vmax=100, aspect="auto")
for (y, x), v in np.ndenumerate(matrix):
    ax.text(x, y, str(v), ha="center", va="center", fontsize=9, color="white" if v >= 64 else "#10253a")
ax.set_xticks(range(20))
ax.set_yticks(range(6), ["无信号", "常联系", "曾回复", "直接收件", "近期标垃圾", "正向信号叠加"])
ax.set_xlabel("合成邮件编号")
fig.colorbar(im, ax=ax, label="优先级分数")
save("10-signals")

fig, ax = plot((6.4, 3.7))
cases = read("contracts")
labels = dict(AgentApprovalFlowTest="审批流程", AgentSendFlowTest="发信流程", AgentTriggerApiTest="触发器",
              McpEndpointTest="MCP 入口", SqliteCredentialBoundaryTest="凭证边界", AgentKeyApiIntegrationTest="Key 集成")
vals = [sum(r["suite"] == key and r["state"] == "passed" for r in cases) for key in labels]
bars = ax.barh(list(labels.values()), vals, height=.57, color=blue)
ax.bar_label(bars, padding=5)
ax.invert_yaxis()
ax.grid(False)
ax.grid(axis="x")
ax.xaxis.set_major_locator(ticker.MaxNLocator(integer=True))
ax.set_xlabel("通过的测试用例数")
ax.margins(x=.1)
save("11-contracts")

sheet = Image.new("RGB", (1560, 1440), "white")
for i, name in enumerate(names):
    with Image.open(out / (name + ".png")) as png:
        thumb = ImageOps.contain(png, (490, 330), Image.Resampling.LANCZOS)
        sheet.paste(thumb, (520*(i%3)+(520-thumb.width)//2, 360*(i//3)+(360-thumb.height)//2))
sheet.save(base / "overview.png")
