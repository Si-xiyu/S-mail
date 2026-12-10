# C2 Bot 会话记录

## 角色

后端实现 Agent。只改 `backend/`，不改 Python agent，不改前端。

## 目标

为内置 Bot 的对话建立可持久化的会话与消息记录，供 Bots 空间的中栏会话列表与右栏聊天使用。自动化流程本轮不做。

## 上下文

- 结构要求：`docs/design/workspace-ia.md` §6
- 现状：Python 侧不落库（`agent/app` 无建表），`session_id` 只用于拼 action id；Java 通过 `AgentFacadeService` 调用 Python。
- 现有会话入口：前端 `GlobalAgentDrawer` 调用 `/api/v1/agent/*`；不要破坏它。

## 数据模型

新增两张表，同时更新 `schema.sql`（H2）与 `db/mysql/01_schema.sql`（MySQL），并为旧库提供升级脚本：

```
bot_session
  id            BIGINT PK
  user_id       BIGINT NOT NULL
  bot_id        VARCHAR(64) NOT NULL      -- 内置 Bot 的稳定标识
  title         VARCHAR(200)
  kind          VARCHAR(16) NOT NULL      -- chat | run
  created_at    TIMESTAMP
  updated_at    TIMESTAMP
  last_message_at TIMESTAMP

bot_message
  id            BIGINT PK
  session_id    BIGINT NOT NULL
  role          VARCHAR(16) NOT NULL      -- user | assistant | tool | system
  content       TEXT
  tool_calls    TEXT                      -- JSON，可为空
  created_at    TIMESTAMP
```

索引：`bot_session(user_id, bot_id, last_message_at)`、`bot_message(session_id, created_at)`。

## 接口

- `GET /api/v1/bots`：内置 Bot 列表。V1 返回一个内置 Bot，标识稳定，结构上支持以后增加。
- `GET /api/v1/bots/{botId}/sessions?kind=all|chat|run`：按 `last_message_at` 倒序，返回摘要（标题、类型、最后一条消息预览、时间）。
- `POST /api/v1/bots/{botId}/sessions`：创建会话，返回 id。
- `GET /api/v1/sessions/{sessionId}`：会话详情与消息列表。
- 现有聊天接口增加可选 `sessionId`：未传则新建会话；返回结果带上 `sessionId`。原有调用方行为不变。

## 规则

- 会话与消息只能被所属用户读写；跨用户访问返回 404。
- 标题取首条用户消息前 40 个字符，空消息用「新对话」。
- `kind=run` 本轮只保留字段，不产生数据。
- 不改 Python 侧协议；持久化在 Java 完成。

## 不在范围

- 自动化流程的触发、调度与执行。
- 多设备同步（预留接口不在本轮）。
- 前端界面（另立 I6）。

## 验收

1. 新增测试：创建会话、连续对话落库、列表按时间倒序、跨用户访问被拒。
2. `mvn test` 通过；现有 Agent 相关测试不回归。
3. 更新 H2 与 MySQL 两套 schema，旧库升级脚本可在现有数据上执行。
4. 提交信息说明表结构、接口和兼容处理。

## 回报

改动文件、接口示例、测试命令与输出、迁移脚本说明、与现有聊天接口的兼容证据。
