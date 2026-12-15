# SMail · 面向智能体的邮件系统

SMail 把邮件分析、发送授权和外部投递分开。工作台和外部智能体共用本机 Core 的邮箱权限与审批逻辑。AI 可以提出回复建议，能否发出由绑定邮箱、密钥策略和审批结果决定。

![SMail 的组件与部署关系](docs/design/arch-2026.svg)

## 启动

使用 JDK 17 以上、Maven、Python 3.10 以上及 Node.js 22.22.2 或兼容版本。安装 [Agent 依赖](agent/requirements.txt) 和前端依赖后，可在 Windows 仓库根目录运行以下命令。

```powershell
python -m pip install -r agent/requirements.txt
npm --prefix frontend ci
.\start-all.ps1 -PythonExe (Get-Command python).Source
```

默认开发环境使用 H2 演示数据。课堂端到端实验单独启动 SQLite、真实调度器和本机规则服务，执行方法见[计时实验](docs/report/architecture/latency.md)。分服务运行、演示账号与部署参数见[运行指南](RUNNING_GUIDE.md)。请只在隔离的本机环境使用演示凭证。

## 代码与论文对照

| 论文 | 检查位置 | 验证问题 |
| --- | --- | --- |
| 第 2 至 4 节 | [工作台](frontend/src/) · [Core](backend/src/main/java/com/smartmail/) · [Agent](agent/app/) · [原生邮件服务](server/src/main/) | 哪个进程负责授权、推理和投递？ |
| 第 3、5、9 节 | [审批服务](backend/src/main/java/com/smartmail/agent/approval/AgentApprovalService.java) · [条件更新](backend/src/main/java/com/smartmail/agent/mapper/AgentSendRequestMapper.java) | 并发批准和撤权如何影响发送？ |
| 第 6 至 8 节 | [任务查询](backend/src/main/java/com/smartmail/analysis/mapper/AiAnalysisTaskMapper.java) · [端到端测试](backend/src/test/java/com/smartmail/analysis/service/AnalysisLatencyIT.java) | SQL 提速后为何还要等待？ |
| 第 9 至 11 节 | [规则回退](agent/app/services/analysis_provider.py) · [上下文窗口](agent/app/llm/provider.py) · [策略替换实验](scripts/architecture/modifiability.py) | 信息在信尾时，怎样验证截断策略？ |

## 实验结果

在十万条合成任务的 SQLite 内存库中，取五条的中位数从 12.586 毫秒降至 0.126 毫秒。独立的三轮突发测试中，30 条本机规则任务的端到端 P95 为 20.342 秒，排队占累计时延的 99.64%。这两项测量使用不同负载。后者从创建任务计到结果读回，未覆盖外部模型、邮件同步或界面刷新。

当前分析路径保留开头四千字符。首尾各半在隔离副本中验证，未改变默认策略。模型故障注入、Token 估算及文本保留实验使用合成输入，不代表线上正确率或账单。

[文档导航](docs/README.md) · [实验方法与图表](docs/report/architecture/README.md) · [原始数据](docs/report/architecture/data/) · [复现实验脚本](scripts/architecture/)
