# Agent Mail All 服务端聚合分页

## 背景

复审发现 Agent Mail 的 All 首屏由前端对每个原生地址串行翻完整个收件箱，再在内存中合并排序、分页。两个问题：

- 首屏请求数随地址数和邮件量增长，最坏是「地址数 × 页数」次请求。
- 每个地址用 OFFSET 逐页扫描。扫描期间其他地址增删邮件会改变总数与页边界，导致跨页漏项或重复。

本阶段把 All 收敛为一次服务端聚合请求。页面与准确总数来自同一条作用域严格的 SQL，不再由前端扫描各地址。

## 阶段提交

- `7f73d5c` 后端单条聚合查询、接口、集成测试与 API 文档。
- `b53aa12` 前端改调聚合接口、删除全量扫描模块、补跨页与竞态测试。

## 服务端

新增只读接口：

```
GET /api/v1/mailbox/agent-inbox?page=1&pageSize=20[&accountId=<nativeAccountId>]
```

- 作用域：当前登录用户、`mail_account.provider = NATIVE`、`native_mailbox.status = ACTIVE` 的 `INBOX`、未删除条目。可选 `accountId` 只取其中一个原生地址。
- 排序：`received_at DESC, item_id DESC`，同一接收时间用条目 ID 稳定排序。
- 返回：现有 `PageResponse<MailboxItemResponse>`，单页最多 50 条（`page`/`pageSize` 非法值归一为 1）。`total` 是该作用域下的准确总数；请求页超出范围时 `records` 为空但 `total` 仍准确。
- 实现：`AgentInboxRepository` 用一条语句，两个派生表分别给出 `COUNT(*)` 与 `LIMIT/OFFSET` 的页；两个派生表由同一个 `SCOPE` 常量生成，谓词不会漂移。外层 `LEFT JOIN` 保证空页仍有一行携带总数。
- 兼容：只使用 H2（MODE=MySQL）、MySQL 8、SQLite 都支持的派生表、布尔字面量和 `LIMIT ? OFFSET ?`。没有使用 MySQL 专有语法，也没有修改任何 SQLite 工作树的存储文件。本轮用 H2 实跑验证；未启动真实 MySQL 8 与 SQLite 实例，兼容性按语法与现有 SQLite mapper 的写法核对。
- 为什么不直接用 CTE：H2 2.x 会把「被第二个 CTE 引用的参数化 CTE」求值为空，导致 `total` 静默变成 0（本地探针已复现）。因此保留单条语句，但用两个派生表承载页与计数。

`AgentInboxService` 复用 `MailboxService` 现有的 `MailboxItemResponse` 映射（包括分类、预览和来源地址），不新增列表 DTO。

## 前端

- `AgentMailPage` 的 All 改调 `listAgentInbox(page, pageSize)`，不再调用 `collectAccountInbox`，也不再保存全量 `allItems`。
- 删除 `views/agent-mail/mergeInbox.ts` 及其测试，前端不再承担跨地址合并、去重、排序和总数计算。
- 翻页、刷新、切换地址时继续用请求序号丢弃迟到响应；All 的 `page`/`pageSize`/`total` 一律以服务端返回为准。
- 单地址文件夹视图保持原有 `listAccountMailbox` 行为不变。

## 测试

- 后端定向：`cd backend && mvn -Dtest=AgentInboxApiTest test`
  - `tests=7, failures=0, errors=0`。
  - 覆盖：3 个原生地址交错 45 封邮件的三页跨页顺序与总数、同 `received_at` 按 `item_id` 倒序、空页仍返回准确总数、作用域排除非原生/PENDING/DELETING/DELETED/他人地址/已删除/非收件箱条目、`accountId` 单地址过滤、分页参数归一与上限、匿名 401。
- 后端全量：`cd backend && mvn test`
  - `tests=224, failures=0, errors=0, skipped=0`，`BUILD SUCCESS`。
- 前端全量：`cd frontend && npm test`
  - `16` 个测试文件、`101` 项通过。
  - AgentMailPage 定向 7 项覆盖：单次聚合请求、多地址三页由服务端返回、切走后丢弃迟到的 All 响应、刷新竞态、失败重试、单地址文件夹与线程作用域、空状态。
- 前端构建：`cd frontend && npm run build`（含 `vue-tsc`）通过。
- 环境说明：本机 DSH 沙箱下 Vitest/Vite 的 esbuild 子进程 spawn 返回 EPERM，前端测试与构建在完整权限下执行；构建时系统临时目录清理被拒绝，把 `TEMP`/`TMP` 指向工作区临时目录后通过。没有因为工具限制跳过源码类型检查或生产构建。

## 外部 Key 的 READ_DETAIL ALLOW 审计归因（最小实现方案）

现有 `agent_access_audit` 已能提供可信的精确归因，不需要推断 Bot：

- `AgentMailReadService.detail` 对每次详情读取写 `action='READ_DETAIL'`、`decision='ALLOW'`，`resource` 精确到 `mailbox:<TYPE>:<id>/item:<itemId>`，并带 `key_id`、`user_id`、`mailbox_type`、`mailbox_id`、`principal`。
- 最小实现：新增一个只读查询（列表页可批量查，避免 N+1），按当前用户 + 条目对应的原生邮箱 + `resource='mailbox:NATIVE:<mailboxId>/item:<itemId>'` + `action='READ_DETAIL'` + `decision='ALLOW'` 取最近一条，并 `JOIN agent_api_key a ON a.id = audit.key_id AND a.user_id = audit.user_id AND a.mailbox_id = audit.mailbox_id`。只有 join 到属于同一用户、同一邮箱的 Key 行时才返回 `keyName`/`keyPrefix`/`readAt` 供界面显示「外部 Key 读取：<name>（<prefix>）」。
- 可信边界：`key_id` 为空、Key 行已不存在、Key 与邮箱/用户不匹配、`resource` 对不上条目时不显示归因；不把 `principal`、邮箱名、`user_agent` 或 `client_ip` 猜成 Bot/Agent，也不把工作台自己的读取显示为外部 Key。
- 展示方式：最小改动是详情抽屉增加一个只读字段，或新增 `GET /api/v1/mailbox/items/{itemId}/external-reads`；不需要新表，也不需要改审计写入路径。
