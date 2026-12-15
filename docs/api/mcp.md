# Core MCP 网关与触发 Hook

本文描述 SMail Core 面向外部 Agent 的 **MCP（Model Context Protocol）** 入口，以及把「收到新邮件」「定时到期」转成内置 Bot 自动运行或本地外部 Agent Webhook 的触发引擎。产品边界与 Key 权限规则见 [项目说明](../../README.md) 和 [Agent API](./agent-api.md)。

## 1. MCP 端点

| 项 | 值 |
| --- | --- |
| 端点 | `POST /mcp` |
| 传输 | Streamable HTTP，请求与响应均为 `application/json`；无状态，不依赖 `Mcp-Session-Id` |
| 协议 | JSON-RPC 2.0，支持单请求与批量数组 |
| 鉴权 | `X-SMail-Key: smk_...` 或 `Authorization: Bearer smk_...` |
| 权限 | 与 REST Agent API 同一把 Key、同一套邮箱范围、读取权限和发信规则 |

未带 Key、Key 无效或已撤销时返回 HTTP 401，响应体是 JSON-RPC 错误（`code=-32001`）。MCP 不会把原始 Key 写进响应或日志；审计仍落在 `agent_access_audit`。

### 支持的 JSON-RPC 方法

| 方法 | 说明 |
| --- | --- |
| `initialize` | 返回 `protocolVersion`、`capabilities.tools`、`serverInfo` |
| `notifications/initialized` | 通知，无 `id`，返回 HTTP 202 |
| `ping` | 返回空结果 |
| `tools/list` | 返回 5 个工具及 JSON Schema |
| `tools/call` | 执行工具；业务错误放在 `result.isError=true` 的文本里 |
| `resources/list`、`prompts/list` | 返回空列表，便于通用客户端探测 |

协议版本接受 `2025-06-18`、`2025-03-26`、`2024-11-05`；客户端请求其他版本时返回服务端最新版本 `2025-06-18`。

### 工具

| 工具 | 作用 | 权限 |
| --- | --- | --- |
| `smail_whoami` | 查看当前 Key 身份、绑定邮箱和权限 | 无需读取权限 |
| `smail_list_messages` | 按 `folder`（INBOX/SENT/TRASH/JUNK）分页列邮件，`pageSize` 最大 50 | Key 必须有读取权限 |
| `smail_search_messages` | 关键词、发件人、已读、星标、分类、日期过滤，`pageSize` 最大 50 | 同上 |
| `smail_get_message` | 按 `itemId` 读正文、收件人和附件元数据 | 同上 |
| `smail_send_email` | 以 Key 绑定邮箱发信，遵守 `FORBIDDEN` / `APPROVAL_REQUIRED` / `ALLOWED` | Key 发信规则 |

工具参数里**没有** `mailboxId` 或 `from`：邮箱范围只能来自 Key，不能由外部 Agent 指定。`smail_send_email` 暂不支持附件；需要附件时走 REST `POST /api/v1/agent/mail/send`。

### 最小调用示例

```bash
# 1. 握手
curl -sS http://127.0.0.1:8080/mcp \
  -H "X-SMail-Key: smk_xxx" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"demo","version":"1.0"}}}'

# 2. 发现工具
curl -sS http://127.0.0.1:8080/mcp \
  -H "X-SMail-Key: smk_xxx" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'

# 3. 调用工具
curl -sS http://127.0.0.1:8080/mcp \
  -H "X-SMail-Key: smk_xxx" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"smail_list_messages","arguments":{"folder":"INBOX","page":1,"pageSize":10}}}'
```

完整可执行客户端见 `scripts/demo/mcp-client.mjs`。

## 2. 触发 Hook

### 数据模型

`agent_trigger` 一行描述一个触发器：

| 字段 | 说明 |
| --- | --- |
| `trigger_type` | `MAIL_RECEIVED`（收到新邮件）或 `SCHEDULE`（cron 定时） |
| `target_type` | `BOT`（唤醒内置 Bot）或 `WEBHOOK`（唤醒本地外部 Agent） |
| `bot_id` | BOT 目标的内置 Bot；V1 只有 `builtin-assistant` |
| `webhook_url` / `webhook_secret` | WEBHOOK 目标地址与 HMAC 密钥；密钥只在创建时返回一次 |
| `cron_expression` | SCHEDULE 必填，Spring 6 段 cron（秒 分 时 日 月 周） |
| `mailbox_id` | 可选，只对该 Core 邮箱触发；为空表示账户内全部邮箱 |
| `enabled` | 是否启用 |
| `last_fired_at` / `last_status` / `last_detail` / `last_session_id` | 最近一次触发结果，便于排障和界面展示 |

### 收信 Hook

`ProviderMailService.apply` 在**新** INBOX 邮件入库后、事务内发布 `AgentTriggerEvent`；监听器使用 `@TransactionalEventListener(AFTER_COMMIT)`，只有提交成功才投递，回滚或重复同步不会触发。Gmail、通用 IMAP/SMTP 和原生邮箱都走同一条 `apply` 路径，因此三类邮箱共用同一个 hook。

首次同步、授权变更重建缓存或长时间离线追平会把历史邮件当作新邮件批量入库。默认只对**最近 60 分钟**内收到的邮件触发，窗口由 `smartmail.agent-triggers.mail-max-age-minutes` 控制；超过窗口的邮件只入库、不唤醒 Agent。

### 定时 Hook

`AgentTriggerService.tick` 每 15 秒运行一次（`smartmail.agent-triggers.tick-ms` 可调），对启用中的 SCHEDULE 触发器用 Spring `CronExpression` 计算 `next(lastFiredAt/createdAt)`；到期先写 `last_fired_at` 再异步执行，避免同一 cron 周期重复唤醒。

手动测试更新执行结果，保留定时游标。排队任务在执行前重读触发器配置，跳过已删除、已停用或执行配置已变更的任务。

### 唤醒内置 Bot

`BotTriggerRunner` 创建 `kind=run` 的 Bot 会话，把触发原因写成用户消息，再调用现有 Bot 对话链路（Core → Python Agent 插件 → 规则回退）。结果写入同一 run 会话，`last_session_id` 指回该会话。Bots 空间可按 `kind=run` 查看；失败也会在会话里留下错误文本，不会静默丢失。

### 唤醒本地外部 Agent（Webhook）

Core 向 `webhook_url` POST 一个稳定事件 JSON：

```json
{
  "event": "mail.received",
  "deliveryId": "6f0c...",
  "occurredAt": "2026-12-10T20:00:00",
  "trigger": { "id": 3, "name": "本地 Agent", "type": "MAIL_RECEIVED" },
  "mailbox": { "id": 7, "address": "agent@smail.local" },
  "message": {
    "itemId": 42,
    "mailId": 41,
    "subject": "预算确认",
    "sender": "alice@example.net",
    "folder": "INBOX",
    "receivedAt": "2026-12-10T19:59:58"
  }
}
```

请求头：

| 头 | 值 |
| --- | --- |
| `X-SMail-Event` | `mail.received` / `schedule.tick` / `trigger.test` |
| `X-SMail-Delivery` | 本次投递 UUID，可用于幂等 |
| `X-SMail-Trigger` | 触发器 ID |
| `X-SMail-Signature` | `sha256=<HMAC-SHA256(secret, 原始请求体) 的十六进制>` |

外部 Agent 验签后用自己持有的 Key 调 REST 或 MCP 读信/回信。Webhook 请求**不携带** Agent Key，也不携带上游邮箱凭证。2xx 视为送达，其他状态和网络错误会记录为 `FAILED` 并保留错误摘要。

Webhook 默认只允许回环地址（`localhost`、`127.0.0.1`、`::1`）。局域网或公网目标必须显式配置 `smartmail.agent-triggers.webhook-allowed-hosts`（逗号分隔），避免普通账户把 Core 当作内网探测/SSRF 跳板。

## 3. 管理接口（登录会话）

| 方法与路径 | 用途 |
| --- | --- |
| `GET /api/v1/agent-triggers` | 列出当前账户的触发器 |
| `POST /api/v1/agent-triggers` | 创建；WEBHOOK 响应含一次性 `webhookSecret` |
| `PATCH /api/v1/agent-triggers/{id}` | 局部更新（名称、启用、cron、URL、密钥等） |
| `DELETE /api/v1/agent-triggers/{id}` | 删除 |
| `POST /api/v1/agent-triggers/{id}/test` | 同步执行一次测试触发，返回真实结果 |

创建示例：

```json
{
  "name": "来信即唤醒",
  "triggerType": "MAIL_RECEIVED",
  "targetType": "BOT",
  "botId": "builtin-assistant"
}
```

```json
{
  "name": "每分钟摘要",
  "triggerType": "SCHEDULE",
  "targetType": "BOT",
  "cronExpression": "0 * * * * *"
}
```

```json
{
  "name": "本地 Agent",
  "triggerType": "MAIL_RECEIVED",
  "targetType": "WEBHOOK",
  "webhookUrl": "http://127.0.0.1:8799/hook"
}
```

## 4. 安全与限制

- 触发器和 MCP 都按账户/Key 收敛，跨用户访问返回 404/401。
- Webhook URL 默认只允许回环主机；其他主机必须显式加入 `smartmail.agent-triggers.webhook-allowed-hosts`，避免 SSRF 与内网探测。
- 每次触发（成功/失败）写入 `agent_access_audit`，动作 `TRIGGER_FIRE`，资源为 `trigger:<id>/<eventType>`。
- Webhook 密钥在数据库中明文保存以支持 HMAC 验签；生产应使用 Core 的加密配置保护数据库。
- 内置 Bot 自动运行依赖 Python Agent 插件；插件不可用时 run 会话会记录失败原因，但不会重试。
- 收信 hook 的触发点是 Core 完成入库时（同步或手动同步），不是 SMTP `RCPT TO` 瞬间。
- 同一事件可以配置多个触发器；每个触发器独立异步执行，互不阻塞。

### MCP 入口的额外边界（2026-12-11 补齐）

- **请求体上限**：`/mcp` 单独限制 1 MiB（`SMARTMAIL_MCP_MAX_REQUEST_BYTES`），超过直接在过滤器返回 413，不进入鉴权与 JSON 解析。发信接口仍是 32 MiB（`SMARTMAIL_AGENT_MAX_REQUEST_BYTES`）。
- **Origin 校验**：不带 `Origin` 的本地 Agent 直接放行；浏览器请求的 `Origin` 必须命中 `SMARTMAIL_MCP_ALLOWED_ORIGINS`（默认 `http://localhost:*,http://127.0.0.1:*`，逗号分隔，支持 `:*` 通配端口），否则返回 403 + JSON-RPC `-32600`。用于阻断 DNS rebinding 与恶意页面跨源调用。
- **发信参数校验**：MCP 与 REST 共用 `AgentSendMailRequest` 的约束（收件人/抄送/密送各 ≤100、主题 ≤255、正文 ≤1,000,000 字符、`clientRequestId` ≤128）。违反时返回 `result.isError=true`，文本包含 `400`，不会落库。
- **发信审计**：`smail_send_email` 每次调用写一条 `agent_access_audit`，`action=SEND_MAIL`；成功/待审批记 `ALLOW`（resource=`request:<id>`），`FORBIDDEN` 等拒绝记 `DENY`（resource=`mailbox:<address>`），reason 为发信状态或错误码。
- **异常脱敏**：工具内非业务异常只回 `SMail 工具执行失败，请稍后重试`，堆栈与消息只进服务端日志。
