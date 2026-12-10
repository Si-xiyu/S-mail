# Agent MCP 网关与触发 Hook 交付记录

日期：2026-12-10
分支：`Si-xiyu/agent-hooks`（worktree `C:/Users/16832/orca/workspaces/Email/agent-hooks`，基于 `dev/workspace-redesign-2@9cf9b5c`）

## 1. 结论

本轮补齐了三块此前缺失的能力，并用真实进程验证：

1. **Core MCP 网关**：`POST /mcp` 使用 JSON-RPC 2.0 / Streamable HTTP，复用现有 Agent Key 与邮箱权限，提供 5 个邮件工具。官方 MCP Inspector CLI 已成功完成 `initialize`、`tools/list` 和 `tools/call`，不是自写客户端的自证。
2. **收信与定时 Hook**：新 INBOX 邮件入库提交后触发，或按 6 段 cron 定时触发；目标可以是内置 Bot（生成 `kind=run` 会话）或本地外部 Agent Webhook（HMAC 签名）。
3. **内置 Bot 唤醒**：真实 Python Agent 在线时，收信触发的 run 会话能读到具体邮件并给出摘要；定时触发会带上未读数量和最近一封未读邮件，避免规则模式拿整段提示当关键词搜索。

## 2. 实现

### MCP

| 文件 | 作用 |
| --- | --- |
| `backend/.../mcp/McpController.java` | `/mcp` HTTP 入口，Key 鉴权、批量请求、401/400 响应 |
| `backend/.../mcp/McpServer.java` | JSON-RPC 协议、`initialize`/`ping`/`tools/list`/`tools/call` |
| `backend/.../mcp/McpToolService.java` | 工具参数校验与执行，复用 `AgentMailReadService` / `AgentSendService` |

工具：`smail_whoami`、`smail_list_messages`、`smail_search_messages`、`smail_get_message`、`smail_send_email`。邮箱范围只能来自 Key，工具参数中没有 `mailboxId` 或 `from`。

### 触发引擎

| 文件 | 作用 |
| --- | --- |
| `trigger/AgentTriggerService.java` | CRUD、收信监听、cron 轮询、测试触发、状态落库 |
| `trigger/BotTriggerRunner.java` | 创建 run 会话并调用现有 Bot 链路；定时事件附带最近未读上下文 |
| `trigger/WebhookDispatcher.java` | 事件 JSON、`X-SMail-Signature` HMAC、2xx 判定 |
| `trigger/AgentTriggerController.java` | `/api/v1/agent-triggers` 管理接口 |
| `trigger/AgentTriggerConfig.java` | 有界执行线程池 |
| `provider/ProviderMailService.java` | 新 INBOX 邮件入库后发布事件（事务提交后监听） |

### 数据与迁移

- 新表 `agent_trigger`：MySQL `01_schema.sql` + `13_agent_trigger.sql`，SQLite `01_schema.sql` + `04_agent_trigger.sql`（v4），H2 `schema.sql`。
- `SqliteSchemaInitializer` 注册 v4；真实 SQLite profile 启动日志确认 `v1→v2→v3→v4`，`/actuator/health=UP`。
- `BotSessionService` 新增 `createRunSession`，复用原有事务与消息落库。

### 文档与演示

- `docs/api/mcp.md`：端点、工具、触发器 API、Webhook 签名。
- `docs/design/agent-hooks.md`：边界、一致性、已知取舍。
- `docs/api/agent-api.md`、`docs/README.md`、`RUNNING_GUIDE.md`：交叉引用与运行说明。
- `scripts/demo/run-demo.ps1`、`mcp-client.mjs`、`local-agent.mjs`、`README.md`：一键演示。

## 3. 自动化验证

| 范围 | 结果 |
| --- | --- |
| 后端全量 | **274 tests / 0 failures / 0 errors**（`mvn -B test`，BUILD SUCCESS） |
| 新增定向 | `McpEndpointTest` 3 项、`AgentTriggerApiTest` 4 项、`SqliteSchemaInitializerTest` 4 项，共 11 项通过 |
| 覆盖点 | 无 Key 401、握手/批量/通知 202、5 个工具、读取权限、越权参数被忽略、发信 `FORBIDDEN` 403 / `APPROVAL_REQUIRED` PENDING、撤销后 401、触发 CRUD、跨用户 404、Bot run 会话、定时 tick、事务提交后收信 hook、Webhook 204 + HMAC 验签、SQLite v4 迁移 |

## 4. 真实进程演示

运行栈：

- Core：H2 dev profile，`127.0.0.1:8180`，`SMARTMAIL_AGENT_KEY_STUB_ENABLED=false`；
- Python Agent：`127.0.0.1:8000`；
- SMail Server：`127.0.0.1:8190`，入站 SMTP `127.0.0.1:2525`；
- 本地外部 Agent：`127.0.0.1:8799/hook`。

过程与结果：

1. 创建原生邮箱 `mcpdemo4771@smail.local`，签发 `APPROVAL_REQUIRED` Key，前缀 `smk_L3u6VLoESd3E`。
2. 创建两个收信触发器：`demo mail -> bot`、`demo mail -> local agent`。
3. 从 `alice@example.net` 向该地址投递 SMTP 邮件，Core 同步 `imported=1`。
4. 两个触发器都变成 `lastStatus=OK`：
   - Bot：run 会话 id=1，用户消息记录发件人/主题，助手回复“当前邮件来自 alice@example.net，主题为…核心内容：Please confirm the quarterly budget before Friday.”；
   - Webhook：HTTP 204，外部 Agent 验签后通过 MCP 读到同一封邮件，并发出 `APPROVAL_REQUIRED` 回信，状态 `PENDING`。
5. 官方 `@modelcontextprotocol/inspector` CLI：
   - `--method tools/list` 返回 5 个工具；
   - `--method tools/call --tool-name smail_list_messages` 返回真实 INBOX 记录（itemId 13）。
6. 定时触发器 `scheduled-digest`（`*/20 * * * * *`）：真实 `@Scheduled` tick 后 `lastStatus=OK`，会话 id=2，用户消息为“当前收件箱有 4 封未读邮件。最近一封来自 alice@example.net，主题「MCP demo inbound 210441」…”，助手给出该邮件摘要。
7. SQLite profile 全新库启动：迁移到 v4，健康检查 UP。

证据文件（本机临时目录，UTF-8）：

- `C:\Users\16832\AppData\Local\Temp\smail-agent-hooks-demo\evidence-session-mail-hook2.json`
- `...\evidence-session-schedule2.json`
- `...\evidence-triggers-final.json`
- `...\local-agent.out.log`

## 5. 发现与限制

1. **dev profile 的 Key stub 会掩盖真实发信校验**：`SMARTMAIL_AGENT_KEY_STUB_ENABLED` 默认 true 时，读取走 A03 正常，但 A04 发信使用 stub，真实 Key 返回 401。演示与联调必须显式设为 false；生产本来就应关闭。已在 `RUNNING_GUIDE` 和演示 README 标注。
2. **内置 Bot 只有一个**：`builtin-assistant`，没有独立运行时身份；触发唤醒的是用户账户下的 run 会话。没有配置 LLM 时回答来自确定性规则，质量有限；本轮已让定时触发带上具体未读邮件，但完整的“未读汇总”仍需 LLM 或后续 Bot 工具扩展。
3. **收信 hook 的时机是 Core 入库提交后**，不是 SMTP `RCPT TO` 瞬间；客户端不同步就不会触发。原生邮箱可用手动同步，Gmail/IMAP 默认 90 秒定时同步。
4. **定时 claim 仅适用于单实例**：多实例部署需要条件更新或分布式锁。
5. **Webhook 未限制私网 URL**：本地联调需要 `127.0.0.1`；生产应加 allowlist/出口策略。
6. **Webhook 密钥明文存库**：用于 HMAC 验签；生产应依赖数据库加密与访问控制。
7. **MCP 发信暂不支持附件**；需要附件时走 REST `POST /api/v1/agent/mail/send`。
8. 触发管理界面尚未做进工作台，当前仅 REST + 演示脚本；MCP 的 `resources`/`prompts` 只返回空列表。

## 6. 复现

```powershell
# 1. 启动 Server（示例）
$env:SMARTMAIL_SERVER_PORT=8190
$env:SMARTMAIL_NATIVE_SERVER_TOKEN='agent-hooks-demo-token'
$env:SMARTMAIL_NATIVE_MAIL_DOMAIN='smail.local'
$env:SMARTMAIL_NATIVE_SMTP_BIND='127.0.0.1'
$env:SMARTMAIL_NATIVE_SMTP_PORT=2525
$env:SMARTMAIL_NATIVE_DELIVERY_MODE='disabled'
java -jar server/target/smartmail-server-0.1.0-SNAPSHOT.jar

# 2. 启动 Python Agent
cd agent
py -3 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
$env:SMARTMAIL_BACKEND_BASE_URL='http://127.0.0.1:8180'
.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000

# 3. 启动 Core（必须关闭 Key stub）
$env:SERVER_PORT=8180
$env:SMARTMAIL_NATIVE_SERVER_BASE_URL='http://127.0.0.1:8190'
$env:SMARTMAIL_NATIVE_SERVER_TOKEN='agent-hooks-demo-token'
$env:SMARTMAIL_NATIVE_MAIL_DOMAIN='smail.local'
$env:SMARTMAIL_AGENT_BASE_URL='http://127.0.0.1:8000'
$env:SMARTMAIL_AGENT_KEY_STUB_ENABLED='false'
java -jar backend/target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev

# 4. 一键演示
powershell -NoProfile -File scripts/demo/run-demo.ps1 -CoreUrl http://127.0.0.1:8180
```
