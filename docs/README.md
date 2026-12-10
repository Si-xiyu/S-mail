# SMail 文档索引

第一次阅读从[项目导航与技术选型](../项目架构与技术选型.md)进入。产品术语、规则与目标验收见 [CONTEXT.md](../CONTEXT.md)。开发顺序见[开发计划](../开发计划.md)，协作和提交要求见 [AGENT.md](../AGENT.md)。

| 文档 | 什么时候看 |
| --- | --- |
| [目标架构图](design/arch.svg) | 核对 Desktop、Core、Server 和外部服务的调用方向 |
| [工作台信息架构](design/workspace-ia.md) | 查工作台的空间划分、各视图职责和跨空间共用概念 |
| [工作台改版验收清单](tasks/acceptance-checklist.md) | 查终验的 28 项可观察结果 |
| [工作台改版验收记录](report/workspace-redesign-acceptance.md) | 查逐项证据、真实服务复跑命令和需 Owner 完成的联调 |
| [Agent Mail 聚合分页](report/agent-mail-all-aggregation.md) | 查原生收件箱作用域、单次查询、排序和多页测试 |
| [邮件头 Key 归因](report/final-mail-attribution.md) | 查逐封邮件的读取和发件证据、脱敏字段和边界 |
| [工作台视觉证据](report/workspace-visual-evidence.md) | 查颜色令牌、源码扫描和 Edge 计算样式结果 |
| [存储架构](design/storage-architecture.md) | 查服务端 MySQL 与客户端 SQLite 的数据归属、同步方向和凭证边界 |
| [视觉语言](design/visual-language.md) | 查颜色、字体、形状、图标、组件和动效的取值 |
| [实施与验收记录](design/unified-inbox.md) | 查现有实现、已有测试证据和待联调项 |
| [原生邮箱选型与验收](design/native-mail-server.md) | 查邮件基础设施候选、DNS/资源清单、外测缺口和复验步骤 |
| [Core ↔ Server 对接契约](design/native-mail-core-contract.md) | 查内部认证、创建/删除/读取/发信接口、错误码和重试语义 |
| [原生邮箱 Server 说明](../server/README.md) | 本地启动、配置、SMTP 行为、测试与上线检查 |
| [运行与部署指南](../RUNNING_GUIDE.md) | 本地启动、MySQL 持久化、构建测试和公网联调 |
| [前端开发指南](FRONTEND_GUIDE.md) | 查工作台、邮箱选择、发送与详情组件 |
| [前端 API](api/frontend-api.md) | 查当前 Spring Boot 业务接口 |
| [第三方邮箱 Provider 契约](api/mail-provider-contract.md) | 对接账号连接测试、绑定、同步、断开和工作台字段 |
| [A01 第三方邮箱联调记录](design/a01-provider-verification.md) | 查 Gmail/QQ/通用 IMAP 的自动化证据、真实联调清单与审查记录 |
| [Agent 发信与审批 API](api/agent-send-approval.md) | 查 Key 校验、三种发信模式、审批接口与对接契约 |
| [A04 发信审批交付记录](report/a04-send-approval-delivery.md) | 查 A04.1–A04.2 的提交、接口、迁移、测试和审查记录 |
| [A05 原生邮箱集成交付记录](report/a05-native-integration-delivery.md) | 查原生邮箱 Core 接口、删除/重建、MySQL 迁移、真实联调和缺口 |
| [Agent Plugin API](api/agent-plugin-api.md) | 查 Java 与 Python Agent 之间的内部接口 |
| [Agent Key 与外部读取 API](api/agent-api.md) | 查邮箱级 Key、外部 Agent 读取、审批校验和按邮箱撤销入口 |
| [Core MCP 网关与触发 Hook](api/mcp.md) | 查 MCP 端点、工具、触发器的管理接口、Webhook 签名和限制 |
| [Agent Hook 与 MCP 网关设计](design/agent-hooks.md) | 查触发引擎边界、收信/定时事件一致性与后续扩展 |
| [Agent MCP 与触发 Hook 交付记录](report/agent-mcp-hooks.md) | 查真实进程演示、测试数字、官方 Inspector 证据和已知限制 |
| [Agent 开发说明](../agent/README.md) | 启动和验证 FastAPI 服务 |

[阶段报告](report/)、[后端合并记录](../backend/log/)和 [Agent 合并记录](../agent/log/)记录当时的实现、测试和已知问题。新增验收证据时记录具体版本、环境和验证步骤。
