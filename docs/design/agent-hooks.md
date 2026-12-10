# Agent Hook 与 MCP 网关设计

## 背景

改造前 Core 只有两套面向 Agent 的能力：

1. **REST Agent API**：外部 Agent 用 `smk_` Key 读信、发信、查审批；
2. **内置 Bot**：工作台发起 chat，走 Core → Python Agent 插件 → 规则回退。

缺少的是「外部 Agent 怎么用标准协议接入」和「邮件事件怎么主动唤醒 Agent」。MCP 网关与触发引擎补上这两块，同时保持现有 Key 权限模型不变。

## 边界

```text
              ┌──────────────────────── Core ────────────────────────┐
 Gmail/IMAP ──┤ ProviderMailService.apply ──┐                        │
 Native SMTP ─┤ (新 INBOX 邮件入库)          │ AFTER_COMMIT           │
              │                              ▼                        │
              │                    AgentTriggerService               │
              │                     ├── BOT → BotTriggerRunner        │
              │                     │        └── Bot run 会话          │
              │                     └── WEBHOOK → 本地外部 Agent      │
              │                                                        │
 外部 Agent ──┤ POST /mcp (JSON-RPC) → McpServer → McpToolService      │
              │        └── Agent Key 鉴权 + 邮箱范围                   │
              │ POST /api/v1/agent-triggers/{id}/test（管理/演示）      │
              └────────────────────────────────────────────────────────┘
```

- 触发引擎只做「唤醒」，不替 Agent 决定业务动作。内置 Bot 仍是聊天式运行；外部 Agent 收到 Webhook 后自己用 Key 调 MCP/REST。
- MCP 与 REST 共用 `AgentKeyService`、`AgentMailReadService`、`AgentSendService`，不复制权限判断。
- 触发器是账户级配置，不引入 Bot 运行时身份，也不改变 Key 的邮箱范围。

## MCP 协议选择

使用 **Streamable HTTP + JSON-RPC 2.0**，不引入官方 SDK：

- 无状态，Core 多实例部署时不需要粘性会话；
- 响应固定 `application/json`，客户端不需要解析 SSE；
- 只实现 `initialize`、`ping`、`tools/list`、`tools/call`，足够覆盖邮件读写；
- 工具错误用 `result.isError=true`，协议错误用 JSON-RPC `error`，与 MCP 约定一致。

没有采用 stdio 传输：Core 是常驻服务，stdio 需要每个客户端单独拉起进程，无法复用认证和邮箱同步。

## 收信事件的一致性

`ProviderMailService.apply` 在同步事务内写 `mail_message`、`mailbox_item` 和 provider 映射，只有该事务提交后才应该唤醒 Agent。因此：

- 事件用 `@TransactionalEventListener(AFTER_COMMIT)` 接收；
- 回滚、重复同步（`apply` 命中已有缓存直接返回 0）不会触发；
- 首次同步/重建缓存会把历史邮件当新邮件入库，因此只对 `mail-max-age-minutes`（默认 60 分钟）内的邮件触发；
- 事件里带 `itemId`，内置 Bot 用 `CURRENT_MAIL` 精确读取该邮件，而不是靠关键词猜；
- Webhook 在独立线程池执行，慢的外部 Agent 不会拖住邮件同步；队列满时用 `CallerRunsPolicy` 在提交线程执行，避免拒绝异常从 AFTER_COMMIT 冒泡把已提交的同步改判失败。

已知取舍：触发点是 Core **入库时**，不是 SMTP `RCPT TO` 瞬间；如果客户端从不触发同步，收信 hook 也不会运行。定时同步默认 90 秒一次，原生邮箱可通过 `POST /api/v1/native-mailboxes/{id}/sync` 手动拉取。

## 定时触发

- 只支持 Spring 6 段 cron，避免再引入 cron 解析库；
- 每 15 秒轮询一次，`next(lastFiredAt)` 到期才执行；
- 用 `last_fired_at` 条件更新原子抢占，抢占成功才异步跑，确保同一周期不重复；
- 失败写 `last_status=FAILED` 与 `last_detail`，管理接口可见。

没有做分布式租约：V1 Core 是单实例；条件抢占已经能防止同一实例的 tick 重叠，但多实例下仍建议使用数据库行锁或分布式调度。

## 内置 Bot 唤醒语义

- 新建 `kind=run` 会话，`title` 先写「自动运行：触发器名」，第一条用户消息记录触发原因；
- 复用 `AgentFacadeService.chat`，因此自动运行同样受用户 AI 开关、LLM 配置和工具策略约束；
- 插件不可用时把错误写回 run 会话，保留可观察结果；
- `last_session_id` 让管理接口和后续界面能直接跳到这次运行。

## 外部 Agent 唤醒语义

- Webhook 是「通知」，不是「委托执行」：事件里没有 Key，外部 Agent 必须自己持有 Key；
- HMAC 签名覆盖原始请求体，外部 Agent 应先验签再解析；
- `X-SMail-Delivery` 提供幂等键；
- 2xx 为送达；4xx/5xx、超时、连接失败都记 `FAILED`；
- 当前默认只允许回环 URL；其他主机必须显式配置 `webhook-allowed-hosts`，避免账户被当作内网探测跳板。

## 后续可扩展

- 触发器管理界面（当前仅 REST）；
- 触发器失败重试与退避；
- 收信事件从 Server 推送而不是 Core 轮询；
- Webhook 目标支持 mTLS / 自定义头；
- MCP `resources` 暴露附件下载、`prompts` 暴露邮件摘要模板；
- 多实例下的定时 claim 与事件去重。
