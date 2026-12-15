# SMail 技术文档

## 系统结构

- [组件与部署图](design/arch-2026.svg) 和 [运行指南](../RUNNING_GUIDE.md)
- [客户端 SQLite 配置与凭证边界](design/sqlite-profile.md) 和 [存储设计](design/storage-architecture.md)
- [原生邮箱集成](design/native-mailbox-core-integration.md)、[Core 与 Server 对接契约](design/native-mail-core-contract.md) 和 [Server 配置](../server/README.md)

## 接口与测试

- [工作台接口](api/frontend-api.md) 和 [第三方邮箱连接](api/mail-provider-contract.md)
- [Agent 密钥](api/agent-api.md)、[发信审批](api/agent-send-approval.md) 和 [接口样例](api/samples/)
- [内置分析服务](api/agent-plugin-api.md)、[MCP 与触发器](api/mcp.md) 和 [本地演示](../scripts/demo/README.md)
- [前端浏览器测试](../frontend/e2e/README.md) 和 [原生邮箱集成测试](../scripts/e2e/README.md)

## 论文复核

[实验索引](report/architecture/README.md) 汇总测量口径和图表。[调度时延](report/architecture/latency.md) 对应第 8.3 节，[上下文选择](report/architecture/truncation.md) 对应第 10 节。第 11.2 节的 [代码差异与回归清单](report/architecture/data/modifiability.json) 保留了候选方案和基线的源码指纹。

论文中的短提交号对应原研究仓库。此公开快照以独立历史发布。可在本仓库中按路径和 [文件指纹](report/architecture/data/source-manifest.json) 核对，运行实验无需切换到旧分支。
