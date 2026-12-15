"""Validate archived timings and plot each task without averaging away batch steps."""
from pathlib import Path
import csv
import math
import statistics as st
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

base = Path(__file__).resolve().parents[2] / "docs/report/architecture"
with (base/"data/latency.csv").open() as f:
    rows = list(csv.DictReader(f))
assert len(rows)==31 and rows[0]['burst']=='0'
rows = rows[1:]
assert len({r["mail_id"] for r in rows})==30
for r in rows:
    for k in r:
        if k.endswith('_ms'):
            r[k] = float(r[k])
            assert r[k]>=0
    assert abs(sum(r[k] for k in ('enqueue_ms','queue_ms','process_ms','read_ms'))-r['total_ms'])<.00001

def p95(xs):
    return sorted(xs)[math.ceil(.95*len(xs))-1]

def stats(group):
    times=[r['total_ms'] for r in group]
    print(len(group), 'median, p95, max (ms)', st.median(times),p95(times),max(times),
          'queue fraction',sum(r['queue_ms'] for r in group)/sum(times))
    for key in ('enqueue_ms','queue_ms','process_ms','read_ms'):
        x=[r[key] for r in group]
        print(key,st.median(x),p95(x))

stats(rows)
stats([r for r in rows if int(r['slot'])<=5])
stats([r for r in rows if int(r['slot'])>5])
plt.rcParams.update({'font.family':'Microsoft YaHei','font.size':11,'svg.fonttype':'path'})
fig,axes=plt.subplots(1,2,figsize=(9.4,3.35),layout='constrained')
for j,(color,symbol) in enumerate(zip(['#006866','#c3551d','#32579c'],['o','s','^']),1):
    g=sorted([r for r in rows if int(r['burst'])==j],key=lambda r:int(r['slot']))
    assert [int(r['slot']) for r in g]==list(range(1,11))
    print('round',j,'P95 first, all (ms)',p95([r['total_ms'] for r in g[:5]]),p95([r['total_ms'] for r in g]))
    for ax,key,unit in zip(axes,['total_ms','process_ms'],[1000,1]):
        ax.scatter([int(r['slot'])+.19*(j-2) for r in g],[r[key]/unit for r in g],
                   marker=symbol,color=color,s=28,label=f'第{j}轮')
for ax,label in zip(axes,['入队至结果读回（秒）','单条任务处理（毫秒）']):
    ax.set(xlabel='轮内入队序号',ylabel=label,xticks=range(1,11),ylim=(0,None))
    ax.set_axisbelow(True)
    ax.grid(axis='y',color='#d5dce2',linewidth=.7)
    ax.axvline(5.5,color='#929fa9',ls='--',lw=1)
    ax.spines[['top','right']].set_visible(False)
axes[0].set_ylim(0,24)
axes[0].legend(loc='lower center',ncol=3,fontsize=9,columnspacing=.7,handletextpad=.2,frameon=False)
for ext in ['png','svg']:
    fig.savefig(base/f'figures/14-latency.{ext}',dpi=300)
