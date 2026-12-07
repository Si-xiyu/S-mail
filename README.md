# SmartMail

SmartMail 是一个 AI 邮件工作台。当前代码支持注册登录、站内收发、邮件搜索、附件、分类和本地草稿，并提供异步邮件分析、AI 写作、回复草稿、发送前检查、每日简报和邮件助手。

V1 交付 AI 统一收件箱。外部账号先接 Gmail API + OAuth 2.0，再接 QQ IMAP/SMTP。项目自有域名邮箱须在公网与 Gmail、QQ 双向实际收发，项目网站也须公网可访问。实际域名由团队控制，`smart.com` 是需求示例。交付依据见 [开发计划](./开发计划.md)，当前实现进度见下方验收文档。

- [项目架构与技术选型](./项目架构与技术选型.md) · 现有系统的代码入口和服务边界
- [统一收件箱实施与验收](./docs/design/unified-inbox.md) · 本轮范围、实施顺序、验收场景和待确认事项
- [运行与部署指南](./RUNNING_GUIDE.md) · 本地启动、构建测试及线上部署准备
- [文档目录](./docs/README.md) · 前端指南、实际 API 与历史资料

| 目录 | 用途 |
| --- | --- |
| `frontend/` | Vue 3、TypeScript、Vite 和 Pinia 工作台 |
| `backend/` | Spring Boot、MyBatis-Plus、邮件业务、数据和权限管理 |
| `agent/` | FastAPI 分析、写作和邮件助手服务 |
| `docs/` | 本轮方案、接口文档及迭代记录 |
| `storage/` | 仓库中的运行时存储目录占位，实际附件位置按后端运行配置解析 |

前端通过 Spring Boot API 访问业务，Agent 通过后端内部接口读取授权范围内的业务数据。AI 分析异步运行，基础收发独立可用。接口变更同步更新 [API 文档](./docs/api/frontend-api.md)，功能状态和验收证据记录在 [本轮实施方案](./docs/design/unified-inbox.md) 对应条目中。
