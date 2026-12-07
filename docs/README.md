# SmartMail 文档

当前交付范围以 [开发计划](../开发计划.md) 的 V1 为准，执行与验收见 [统一收件箱实施与验收](./design/unified-inbox.md)。实施文档记录本地已通过的收发与同步流程，以及待真实邮箱和公网环境验证的交付项。接口和启动参数分别由下列文档维护。

| 文档 | 内容 |
| --- | --- |
| [项目架构与技术选型](../项目架构与技术选型.md) | 代码入口、数据模型与服务边界 |
| [运行与部署指南](../RUNNING_GUIDE.md) | 本地启动、构建测试、生产准备和检查 |
| [前端开发指南](./FRONTEND_GUIDE.md) | Vue 工作台的页面、状态及接口接入点 |
| [前端 API](./api/frontend-api.md) | Spring Boot 已注册的业务接口 |
| [Agent Plugin API](./api/agent-plugin-api.md) | 后端与 Python Agent 之间的内部接口 |
| [Agent 开发说明](../agent/README.md) | FastAPI 运行、配置及本地验证 |

[早期阶段报告](./report/)、[后端合并记录](../backend/log/)和 [Agent 合并记录](../agent/log/)保留当时的实现与测试观察。当前验收结果应记录对应提交、环境和实测步骤。
