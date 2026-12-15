"""Render the paired ablation without modifying the original chart collection."""
import csv
import os
from pathlib import Path

import matplotlib as mpl
mpl.use("Agg")
import matplotlib.pyplot as plt
from matplotlib import font_manager, ticker
import numpy as np

base = Path(__file__).resolve().parents[2] / "docs/report/architecture"
out = base / "figures"
out.mkdir(exist_ok=True)
font = "Microsoft YaHei"
if os.getenv("FONT_REGULAR"):
    path = os.environ["FONT_REGULAR"]
    font_manager.fontManager.addfont(path)
    font = font_manager.FontProperties(fname=path).get_name()
font_manager.findfont(font, fallback_to_default=False)
mpl.rcParams.update({"font.family": font, "font.size": 11, "axes.spines.right": False,
                     "axes.spines.top": False, "axes.axisbelow": True, "legend.frameon": False,
                     "svg.hashsalt": "smail", "svg.fonttype": "path"})


def read(name):
    with (base / "data" / (name + ".csv")).open(encoding="utf8") as f:
        return list(csv.DictReader(f))


def save(name):
    fig.savefig(out / (name + ".png"), dpi=360)
    svg = out / (name + ".svg")
    fig.savefig(svg, transparent=True, metadata={"Date": None})
    svg.write_bytes(b"\n".join(line.rstrip() for line in svg.read_bytes().splitlines()) + b"\n")
    plt.close(fig)


labels = {"head": "仅开头", "tail": "仅末尾", "bookends": "首尾各半", "thirds": "首中尾",
          "random": "首尾＋随机", "ranked": "首尾＋关键词", "full": "全文参照"}
summary = {r["method"]: r for r in read("truncation_summary")}
raw = read("truncation")
fig, ax = plt.subplots(figsize=(7.6, 4.45), layout="constrained")
m = np.array([[float(summary[k][f"zone{i}_pct"]) for i in range(1, 6)] for k in labels])
im = ax.imshow(m, aspect="auto", vmin=0, vmax=100, cmap="Blues")
for (i, j), val in np.ndenumerate(m):
    ax.text(j, i, f"{val:.1f}%", ha="center", va="center", color="white" if val >= 58 else "#102943")
ax.set_yticks(range(len(labels)), labels.values())
ax.set_xticks(range(5), ["0–20%", "20–40%", "40–60%", "60–80%", "80–100%"])
ax.set_xlabel("关键句起点在正文中的相对位置")
ax.spines[:].set_visible(False)
ax.tick_params(length=0, pad=6)
fig.colorbar(im, ax=ax, label="关键句完整保留率", format=ticker.PercentFormatter(100))
save("12-position")

fig, ax = plt.subplots(figsize=(7.6, 4.4), layout="constrained")
for j, (key, label, color) in enumerate([("explicit_pct", "含关键词", "#2066a8"),
                                         ("implicit_pct", "不含关键词", "#d65e16")]):
    vals = [float(summary[k][key]) for k in labels if k != "full"]
    bars = ax.barh(np.arange(6)+(j-.5)*.34, vals, height=.32, color=color, label=label)
    ax.bar_label(bars, fmt="%.1f%%", padding=4, fontsize=10)
ax.set_yticks(range(6), list(labels.values())[:-1])
ax.invert_yaxis()
ax.set_xlim(0, 54)
ax.xaxis.set_major_formatter(ticker.PercentFormatter(100))
ax.set_xlabel("关键句完整保留率")
ax.grid(axis="x", color="#e0e5eb")
ax.legend(ncols=2, loc="lower center", bbox_to_anchor=(.5, 1))
save("13-cues")

fig, ax = plt.subplots(figsize=(7.6, 4.45), layout="constrained")
for mode, c, marker in [("head", "#2066a8", "o"), ("bookends", "#d65e16", "s"),
                        ("thirds", "#008572", "^"), ("ranked", "#8251ad", "D")]:
    values = []
    for length in (6000, 12000, 24000):
        a = [int(r["hit"]) for r in raw if int(r["chars"]) == length
             and r["method"] == mode and r["zone"] == "5"]
        assert len(a) == 80
        values.append(100*np.mean(a))
    ax.plot(range(3), values, label=labels[mode], color=c, marker=marker, linewidth=2)
ax.set_xticks(range(3), ["6,000", "12,000", "24,000"])
ax.yaxis.set_major_formatter(ticker.PercentFormatter(100))
ax.set(ylim=(-4, 105), xlabel="正文长度（字符）", ylabel="末尾 20% 区域的关键句完整保留率")
ax.grid(axis="y", color="#e0e5eb")
ax.legend(ncols=4, loc="lower center", bbox_to_anchor=(.5, 1))
save("14-tail")
