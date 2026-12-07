# SMail Agent Plugin API

本文记录 Spring Boot 与 FastAPI 内置 Agent 的当前服务间接口。外部 Agent 的产品入口位于 SMail Core，见 [CONTEXT.md](../../CONTEXT.md)。浏览器调用 Spring Boot 的 [业务接口](./frontend-api.md)。Agent 的实际字段定义见 [分析与健康检查](../../agent/app/schemas/agent.py)、[对话与动作](../../agent/app/schemas/plugin.py)和 [写作与简报](../../agent/app/schemas/writing.py)。

## 连接与认证

开发时 Agent 默认监听本机 8000，业务后端默认使用 8080。后端请求受保护的 Agent 接口时发送 `X-Plugin-Token`，Agent 请求后端的 `/internal/v1/tools` 时发送 `X-Internal-Token`。两边对应的配置需要一致。Agent 插件返回 FastAPI 的 JSON，Spring Boot 内部接口返回 `code`、`message`、`data` 包装。现有兼容任务路由使用受控网络边界，部署时将 FastAPI 及后端内部工具保持在服务端网络。

## 后端调用 Agent

| 方法与路径 | 请求和响应 |
| --- | --- |
| `GET /health`、`GET /plugin/v1/health` | 前者检查 FastAPI 进程，后者提供版本、能力与模型调用统计 |
| `POST /plugin/v1/analysis/mail` | 发送任务、用户和邮箱条目 ID、邮件及插件配置，返回摘要、分类、Junk、优先级、风险提示与 `modelInfo` |
| `POST /plugin/v1/llm/test` | 测试传入的模型配置，返回 `ok`、`provider`、`model`、`latencyMs`、`message` |
| `POST /plugin/v1/agent/chat` | 发送 `sessionId`、`userId`、`scope`、`message`，可传 `context`、`toolPolicy`、`pluginConfig`。返回 `answer`、工具调用与待执行动作 |
| `POST /plugin/v1/agent/actions/execute` | 核对动作类型、参数及确认策略，允许时返回 `DELEGATED` 和 `backendOperation` |
| `POST /plugin/v1/writing/compose`、`POST /plugin/v1/writing/rewrite` | 按 `intent` 或 `content` 生成或改写邮件文本 |
| `POST /plugin/v1/writing/pre-send-check` | 按主题、正文、收件人及附件数量返回检查结果与修改建议 |
| `POST /plugin/v1/briefing/daily` | 基于后端传入的候选邮件生成概览、要点和可回到邮件条目的待办 |
| `POST /api/v1/agent/tasks` | 兼容现有单封邮件 AI 任务，提交 `mailId`、`userId` 及 `summary`、`reply_draft`、`analyze` 中的一种任务 |

自动分析的最小联调请求示例：

```json
{
  "taskId": 1001,
  "userId": 1,
  "mailItemId": 88,
  "mail": {
    "senderEmail": "teacher@smartmail.local",
    "subject": "项目汇报",
    "contentText": "请在明天下午前提交项目进度。"
  },
  "pluginConfig": {
    "aiPluginEnabled": true,
    "llmEnabled": false
  }
}
```

分析和对话的状态包括 `SUCCEEDED`、`PARTIAL`、`FAILED` 和 `DISABLED`。运行时需要同时查看状态和实际使用的模型或回退模式。对话范围为 `CURRENT_MAIL` 或 `GLOBAL`。当前邮件对话以 `context.mailItemId` 指定邮件条目。待执行动作由 Spring Boot 校验用户权限并提交，默认由用户确认，也可根据用户开启的自动执行设置处理白名单动作。Agent 返回 `DELEGATED` 表示可委派给后端，实际执行结果以 Spring Boot 响应为准。这里的确认属于现有内置 Agent 流程，外部 Agent 的逐封发信审批由 Core 按邮箱和 Key 执行。

## Agent 调用业务后端

下表省略 `/internal/v1/tools` 前缀。[InternalToolController.java](../../backend/src/main/java/com/smartmail/internal/controller/InternalToolController.java)

| 方法与路径 | 用途 |
| --- | --- |
| `GET /mails/{mailId}`、`GET /mail-items/{itemId}/context` | 携带 `userId` 读取该用户有权访问的邮件 |
| `GET /mail-search` | 携带 `userId`，可选 `keyword`、`folder`、`accountId`、`sender`、`dateFrom`、`dateTo`、`limit`，返回命中的邮件条目列表 |
| `POST /mails/{mailId}/priority` | 更新该用户的邮件优先级 |
| `POST /ai-results`、`POST /analysis-results` | 保存邮件的 AI 分析结果 |
| `POST /mail-actions`、`POST /mail-actions/execute` | 通过后端执行允许的邮箱动作 |

全局助手的真实邮件结果标为 `BACKEND`。后端搜索不可用时默认返回 `UNAVAILABLE`，仅显式开启开发模拟配置时返回 `MOCK`。规则回退与模拟检索是独立状态。
