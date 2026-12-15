# SMail｜让 AI 参与邮件处理，谁掌握发送权？

2026-12-15 · AI + 软件体系结构 · [原图目录](figures/) · [数据](data/) · [实验脚本](../../../scripts/architecture/)

[基础实验图集（图 01 至 11）](overview.png) · [上下文消融](truncation.md) · [调度实测](latency.md)

## 1　背景

**从读信到代发**　[Microsoft WorkLab 2025](https://www.microsoft.com/en-us/worklab/work-trend-index/breaking-down-infinite-workday) 报告其研究样本平均每天收到 117 封邮件。这是外部背景统计。用户可以快速纠正一条不准确的摘要，误发邮件却可能很难追回。我们因此把分析和执行分开评估。

## 2　做了什么

**调用与部署边界**　从一封需要回复的邮件看三条路径。外部 Agent 可直接调用本机 Core 的 MCP 工具。Core 检查邮箱 Key 的范围与发送策略，决定拒绝、逐封审批或直接提交。工作台提供人工审批，原生 Server 负责原生邮箱服务。另一条异步路径由 Core 取出分析任务，Python Agent 尝试模型分析，无结果时走规则。原生邮箱路径与第三方连接器的边界见[存储说明](../../design/sqlite-profile.md)和[架构原图](../../design/arch-2026.svg)。

**开源邮箱对照**　[Zero README](https://github.com/Mail-0/Zero#readme) 描述 Web、AI Agent 以及 Durable Object 与 R2 邮件存储方案。[Thunderbird 官方说明](https://support.mozilla.org/en-US/kb/imap-synchronization) 解释本地同步如何支持离线正文检索。SMail 同样利用本地数据，展示重点是把控制 Agent 发信的决策放在用户设备。三者图中各选一条路径，未对其他项目缺少哪些能力作推断。公开资料查阅于 2026-12-13。跨产品速度比较还需统一硬件、缓存状态、邮件集、同步完成条件和网络；本组性能实验采用 SMail 自身的单因素消融。

**ATAM 质量属性与取舍**　参考 [CMU SEI 的 ATAM 报告](https://sei.cmu.edu/documents/629/2000_005_001_13706.pdf)，做课堂简化分析。优先讨论控制权、性能，再看可用性与资源效率。没有组织正式利益相关者投票。以两个六要素场景说明如何验证。

|刺激源|刺激|环境|对象|响应|度量|
|---|---|---|---|---|---|
|调度器|取最早 5 条|10 万条、5% 待分析|本地任务表|按时间返回相同结果|索引版 P95 为 0.2753 ms|
|Key 持有人|审批前撤销授权|存在待提交请求|Core 审批流程|取消提交|revokedKeyCancelsBeforeSubmission 通过|

课堂情景可继续演示“先给出草稿，人工确认后发送，再撤销同一把 Key”。云端凭证委托、跨设备审批与检索融合可作为设计延展，单独标注为情景推演，不计入效果统计。

## 3　效果如何

[补充实验：不同截断策略如何影响邮件末尾的关键信息](truncation.md)

|图与原始证据|如何读图|
|---|---|
|[01 查询延迟经验累积分布](figures/01-ecdf.png) · [逐次耗时](data/queries.csv)|10 万条任务下每批取 5 条，两条阶梯曲线分别展示各组 60 次观测中耗时不超过横轴值的比例。|
|[02 批量对照](figures/02-batch.png) · [汇总](data/summary.csv)|颜色区分每批 5 条和 20 条。10 万条时，保留索引的两组中位耗时分别为 0.1256 和 0.2044 ms。|
|[03 正文长度与 Token](figures/03-length.png) · [输入记录](data/tokens.csv)|分析任务中，实线在约 4,000 字符后趋于平坦。虚线展示移除截断后的输入量。|
|[04 规模曲线](figures/04-scale.png) · [逐次耗时](data/queries.csv)|纵轴为对数刻度。从 1 千到 10 万条，取 5 条的中位耗时从 0.0412 增至 0.1256 ms，移除队列索引后从 0.1502 增至 12.5859 ms。|
|[05 三种索引消融](figures/05-index.png) · [汇总](data/summary.csv) · [执行计划](data/plans.csv)|10 万条时，移除索引与保留索引的中位耗时比分别为 100.2、159.0、151.5。队列查询由索引查找变成扫描和临时排序。误差棒表示单轮重采样区间。|
|[06 写入耗时箱线图](figures/06-cost.png) · [写入记录](data/writes.csv)|箱体为四分位区间，中线为中位数，须线按 1.5 倍四分位距定义，空心圆为离群值。同一队列索引使插入 500 行的中位耗时从 3.6524 增至 4.9576 ms，增加约 35.7%。实际收益取决于读写比例。|
|[07 回退消融](figures/07-fallback.png) · [逐请求记录](data/fallback.csv)|50% 注入失败下，模型路径成功 100/200，规则接手另外 100 次，最终 200/200 有结构化结果。斜线由注入比例决定，实验检查回退能否补齐缺失结果。|
|[08 接口异常矩阵](figures/08-provider.png) · [六个夹具](data/provider.csv)|六种情形中三种 HTTP 成功，其中一种有可用模型分析，五种触发规则。异常类型为刻意选取，不能据此估计真实模型成功率。|
|[09 Token 消融](figures/09-tokens.png) · [全部长度](data/tokens.csv)|中文 12,000 字符样例，分析输入从 11,325 降为 3,899 Token。英文同长度从 2,479 降为 948。正文后段信息可能丢失，节省幅度与内容有关。|
|[10 行为信号热力图](figures/10-signals.png) · [逐项分数](data/signals.csv)|同一组 20 个标题，无信号时 1 个达到 HIGH 或以上，常联系时 9 个，前三种正向信号叠加后 19 个。信号叠加可能削弱区分度。|
|[11 后端定向回归](figures/11-contracts.png) · [测试明细](data/contracts.csv)|51/51 通过。可点名并发审批只认领一次、同一请求重试不重复提交、同邮箱两把 Key 独立撤销。仅覆盖所列测试。|

### 从创建任务到结果读回

![本地分析任务的逐条时延](figures/14-latency.png)

[30 条正式任务及 1 条预热记录](data/latency.csv) 对应论文图 5。每轮连续入队 10 条，每轮前 5 条 P95 最大值为 10.219 秒，整轮最大值为 20.373 秒，分别低于 12 和 22 秒的候选预算。合并 30 条的 P95 为 20.342 秒，单条处理时间中位数为 45.44 毫秒。分母取全部正式任务时延之和，排队占 99.64%。这是靠近调度等待上限的突发负载。[运行方法与边界](latency.md)

### 上下文策略的可修改性

运行 [modifiability.py](../../../scripts/architecture/modifiability.py) 会在临时副本里替换分析提示词的一处调用，输出 backend/target/modifiability.json。原版和候选版各通过同一组 45 个用例。六个边界输入中，三封超长邮件的末尾标记仅在候选版保留。网关和审批代码没有改动。可检查[用例清单、源码指纹和补丁](data/modifiability.json)。[位置消融](truncation.md) 单独比较七种方案，不将文本保留率当成模型准确率。

**调度容量**　[调度器](../../../backend/src/main/java/com/smartmail/analysis/task/AnalysisTaskScheduler.java) 每轮完成后等待 10 秒，[处理逻辑](../../../backend/src/main/java/com/smartmail/analysis/service/AnalysisService.java) 每轮最多串行处理 5 条。单调度器持续积压且忽略处理时间时，长期上限为每分钟 30 条。若每条平均耗时 t 秒，忽略其他开销则约为 300 / (10 + 5t) 条每分钟。这是配置推算。SQL 快了约 100 倍，用户仍可能等待一轮调度。可优先验证批量、唤醒策略与模型并发配额。

### 数据口径与复现

- [环境与源码指纹](data/environment.json)。Windows 11、Python 3.13.13、SQLite 3.51.2、Pydantic 2.13.2，固定种子 1213。早期实验和终稿引用的版本号来自原研究仓库，详见[快照映射](data/source-manifest.json)。数据均为合成负载或本次重跑的测试结果。实验分支未改业务代码。
- 使用[项目 DDL](../../../backend/src/main/resources/db/sqlite/01_schema.sql) 和 [Mapper SQL](../../../backend/src/main/java/com/smartmail/analysis/mapper/AiAnalysisTaskMapper.java)。四个独立内存库，完整库与分别删去一条索引的库执行 ANALYZE。时间递增，每 20 条有 1 条待处理，10 个用户轮转，待处理集中在同一用户。邮件和条目各有唯一匹配。每种负载预热 5 对，再随机化组内顺序测 60 对，核对返回值。pending20 是扩展批量。写入预热 3 对测 30 对，复用前 500 条业务键，每轮回滚。单进程热缓存，包含 Python SQLite 调用，不含 Java、磁盘、网络和模型。原始时间为微秒。P95 取最近秩；成对有放回抽样 2,000 次，取中位数比的第 50 和 1950 个顺序统计量。区间仅反映本轮波动。
- [分析入口](../../../agent/app/services/analysis_provider.py) 使用固定成功样例和空结果替身。六档各 200 条，20 个标题重复配不同编号，两种策略共享故障位置。有效返回要求 SUCCEEDED 且摘要、类别、优先级与风险级别非空。另在 HTTP 层替换响应验证真实解析逻辑。热力图直接传入标记，验证[规则引擎](../../../agent/app/services/rule_engine.py)的敏感性，无人工准确率标签。
- [提示词实现](../../../agent/app/llm/provider.py) 在发送前拦截。两段固定中英文文本分别重复到六档长度，对三种任务逐一移除截断。用 tiktoken 0.14.0 的 cl100k_base 对每条消息正文独立编码并求和。只测文本输入，无外部模型请求或实际账单。真实调用观测可参考[健康接口](../../../agent/app/api/routes.py)的 llmUsage，解析失败可能同时计入 calls 和 failures，不能直接相加作分母。

仓库根目录下执行。仅重绘时需 Matplotlib 3.8+、NumPy、Pillow 和微软雅黑，可用 FONT_REGULAR 指定中文字体文件。基础图表输出 PNG 和 SVG，按同名文件配对。重跑会更新对应数据，首次分词需联网缓存公开词表。运行后按新结果同步本页数字。

```powershell
python -B scripts/architecture/figures.py

# 在独立虚拟环境中安装依赖。完整复跑还需 Java 和 Maven。
python -m pip install -r agent/requirements.txt pytest tiktoken matplotlib numpy pillow
python -B scripts/architecture/contracts.py --run
python -B scripts/architecture/measure.py
python -B scripts/architecture/provider_cases.py
python -B scripts/architecture/tokens.py
python -B scripts/architecture/figures.py
python -B scripts/architecture/truncation.py
python -B scripts/architecture/truncation_figures.py
python -B scripts/architecture/modifiability.py
python -B scripts/architecture/latency.py
python -B scripts/architecture/latency_plot.py
```

最后一个命令重绘已归档的时延数据。latency.py 单独保留新一轮 CSV 在 backend/target，便于与归档结果核对。
