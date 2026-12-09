# 终验清单第 10 项：邮件头外部 Key 归因与可选 Bot 绑定

## 范围

终验清单第 10 项要求「邮件头能看出由哪个 Bot、经哪把 Key 使用」。本轮在既有外部 Key 归因上补充可选且持久的 Key → 内置 Bot 绑定：签发 Key 时显式选择一个合法内置 Bot，默认「外部使用」；绑定只用于归因显示，不改变权限，也不让外部客户端获得 Bot 的运行时身份。

明确不做：

- 不修改 Bot 配置本身，不新增 Bot 会话或自动化流程。
- 不修改通知分支负责的 `01_schema.sql` / `11` 迁移，也不修改 SQLite 事务工作的迁移文件。
- 不按邮箱里唯一一把 Key 猜测归属，不给历史 Key 补造 Bot。
- 不显示完整 Key，不返回跨账号记录，不把 Key 认证变成 Bot 认证。

## 数据模型与迁移

新增独立表 `agent_key_bot_binding`，一把 Key 最多一行：

| 列 | 说明 |
| --- | --- |
| `key_id` | 主键，外键指向 `agent_api_key.id`，Key 删除时级联删除 |
| `bot_id` | 签发时显式声明的内置 Bot 稳定标识 |
| `bound_at` | 绑定时间 |

没有行等价于「外部使用」。绑定只在签发时写入，之后不提供修改入口；撤销 Key 不删除绑定，历史归因仍可读到已声明的 Bot。

接线方式（给 Lead）：

1. H2/测试库：`backend/src/main/resources/schema.sql` 已包含建表；`agent_key_bot_binding` 的 DROP 排在外键目标 `agent_api_key` 之前，建表排在其后并保留 `ON DELETE CASCADE` 外键，全部 `@SpringBootTest` 会实际跑一次建库验证。
2. MySQL 全新建库：`db/mysql/01_schema.sql` 已同步同一张表，新装无需额外跑 `12`。
3. MySQL 旧库：`db/mysql/12_agent_key_bot_binding.sql` 保持跨方言 DDL，不含 `USE`，也不含 MySQL 8 不支持的 `CREATE INDEX IF NOT EXISTS`；旧库在完成 Key 相关迁移后显式指定库名执行：
   `mysql -u root -p smartmail < backend/src/main/resources/db/mysql/12_agent_key_bot_binding.sql`。
4. SQLite 客户端：SQLite 工作树负责把该文件登记为 v3 迁移（`classpath:db/mysql/12_agent_key_bot_binding.sql`），本工作树不修改其初始化器。已用 Spring `ScriptUtils` 与 sqlite-jdbc 3.46.1.3 原样执行本文件验证：无 `USE`、建表成功、外键级联删除生效。
5. 若持久库尚未执行该迁移，后端启动和 Key 列表不受影响，只是所有 Key 都按「外部使用」显示；不要回填或猜测 Bot。

## 匹配与展示规则

只读接口：

```
GET /api/v1/mailbox/items/{itemId}/key-attribution
```

1. 读取归因：`agent_access_audit` 中 `action=READ_DETAIL`、`decision=ALLOW`，`user_id=当前用户`，`mailbox_id=item.accountId`，且 `resource` 精确等于 `mailbox:ACCOUNT:<accountId>/item:<itemId>` 或 `mailbox:NATIVE:<accountId>/item:<itemId>`。拒绝事件已在通知中展示，不进入详情归因。
2. 发信归因：邮件位于 `SENT` 文件夹时，按用户和邮箱分页扫描 `agent_send_request` 的 `SUBMITTED` 记录，在 Java 中解析 `result_json` 并对 `mailId` 做完全相等校验。扫描固定批次推进，直到收集够真实命中、记录用完或达到上限；不使用 `LIKE` 粗筛。
3. Bot 归因：每条记录先按 `key_id` 关联 `agent_api_key`，只有 Key 的 `user_id` 属于当前用户且 `mailbox_id` 等于当前邮箱时才读取绑定；随后要求事件时间不早于 `bound_at`，且 `bot_id` 仍是 `BotCatalog` 中的合法内置 Bot，才返回 `bot` 对象。`key_id` 为 null、非数字、Key 已删除、跨用户/跨邮箱、历史无绑定、绑定到已移除 Bot、或事件早于绑定时一律回退为无 Bot 的外部 Key，不抛错也不猜测。
4. 返回字段只有 `operation`、`maskedKey`、`occurredAt` 和可选的 `bot`；不返回拒绝原因、Key 名称或其他非必要字段。`maskedKey` 固定截断为前缀前 8 个字符加 `...`。
5. 前端把带绑定的记录标为「外部 Key · 绑定 <Bot 名>」，不只用 Bot 名称或图标，避免让人误以为这封邮件由内置 Bot 运行时执行；带声明的行保留稳定类 `.key-usage-chip.is-bot` 供 Edge 复验识别。

边界：

- 绑定永远不参与 `AgentKeyAuthFilter`、`AgentMailReadService` 或 `AgentSendService` 的授权判断；读取、发信和邮箱范围仍只由 Key 自身的权限决定。
- 外部客户端用 `X-SMail-Key` 调用工作台/Bot 接口仍被拒绝（401），不会因为绑定获得 Bot 会话或运行时身份。
- `GET /api/v1/agent-api/key` 会返回 `bot`，但仍是 Key 的自省身份，不是 Bot 身份。
- 条目先加载 `mailbox_item` 并校验 `user_id`，其他账号的 item 返回 `404`。

## 改动

后端：

- `backend/src/main/java/com/smartmail/agentkey/entity/AgentKeyBotBinding.java`、`mapper/AgentKeyBotBindingMapper.java`：独立绑定的实体与查询。
- `backend/src/main/java/com/smartmail/agentkey/dto/AgentKeyBotView.java`、`AgentKeyResponse.java`：Key 列表与签发响应附带可选 Bot。
- `backend/src/main/java/com/smartmail/agentkey/dto/IssueAgentKeyRequest.java`：新增可选 `botId`。
- `backend/src/main/java/com/smartmail/bot/service/BotCatalog.java`：提供合法 Bot 查询，未知 Bot 不展示。
- `backend/src/main/java/com/smartmail/agentkey/service/AgentKeyService.java`：签发时校验并持久化绑定；列表批量读取绑定；权限逻辑不变。
- `backend/src/main/java/com/smartmail/agentkey/service/MailItemKeyAttributionService.java`：归属校验、Key 归属确认、绑定时间过滤、有界分批发信扫描、Key 掩码和归因排序。
- `backend/src/main/java/com/smartmail/agentkey/dto/MailItemKeyAttributionResponse.java`：归因条目增加可选 `bot`。
- `backend/src/main/resources/schema.sql`：H2 测试/开发建表。
- `backend/src/main/resources/db/mysql/12_agent_key_bot_binding.sql`：独立 MySQL 迁移。

前端：

- `frontend/src/types/mail.ts`、`api/client.ts`：Key 与归因类型增加可选 Bot。
- `frontend/src/components/AccessControlDialog.vue`：签发时可选合法 Bot，默认「外部使用（默认）」；Key 行显示 Bot 或「外部」；换邮箱、关闭弹窗或 Bot 列表变化时清掉失效选择。
- `frontend/src/views/agent-mail/AgentMailThread.vue`：带绑定的真实记录标为「外部 Key · 绑定 <Bot 名>」，并保留 `.key-usage-chip.is-bot` 识别带声明绑定的行，不把 Bot 名称/图标当作内置运行时身份。

文档：

- `docs/api/agent-api.md`、`docs/api/frontend-api.md`：补充签发参数、响应字段与归因规则。
- `RUNNING_GUIDE.md`：补充旧 MySQL 库显式库名执行 `12` 的命令，并说明全新建库已由 `01_schema.sql` 覆盖。
- `db/mysql/01_schema.sql`：同步 `agent_key_bot_binding` 全新建表 DDL。

## 验证

- `mvn -q -Dtest=AgentKeyBotBindingApiTest test`：通过。覆盖显式绑定持久化、默认外部、非法 Bot 404 且不创建 Key、列表显示、绑定不改变读取/发信权限、未绑定不猜测、撤销后绑定仍保留、外部客户端不能用绑定获得工作台身份。
- `mvn -q -Dtest=AgentKeyServiceTest test`：通过。覆盖签发持久化、非法 Bot 提前拒绝、无绑定不写表、列表按绑定显示、指向已移除 Bot 的旧绑定不显示。
- `mvn -q -Dtest=MailItemKeyAttributionApiTest test`：通过。覆盖允许读取、DENY 排除、精确 item、跨账号隔离、发信 `mailId` 精确匹配、同前缀记录超出首批仍能命中、历史无绑定 `bot=null`。
- `mvn -q -Dtest=AgentKeyAttributionDegradationTest test`：通过。覆盖旧记录 `key_id=null`、发信 `key_id` 非数字、Key 属于其他用户/其他邮箱、读取与发信事件早于绑定时间均安全回退为无 Bot 的外部 Key 且不抛 500。
- SQLite 迁移核实：用 Spring `ScriptUtils` 与 sqlite-jdbc 3.46.1.3 原样执行 `12_agent_key_bot_binding.sql`；脚本无 `USE`，建表成功，`PRAGMA foreign_key_check` 为空，删除 `agent_api_key` 后绑定行按外键级联删除。
- H2 建库核实：`schema.sql` 先 DROP `agent_key_bot_binding` 再 DROP `agent_api_key`，建表保留指向 Key 表的外键；全部后端测试均从空 H2 库执行该顺序。
- `mvn -q test`：全量后端测试通过。
- `npm run test`：17 个测试文件、109 项全部通过；新增换邮箱/重新打开后的失效 Bot 选择清理，以及「外部 Key · 绑定」标注回归。
- `npm run build`：`vue-tsc -b` 与 `vite build` 成功。esbuild 在沙箱内需要更宽的进程与临时目录权限，构建时改用工作区临时目录完成；产物在已忽略的 `dist/`。

## 缺口

- Bot 目录仍只有静态内置 Bot；绑定只覆盖签发时选择，不提供后续修改或解绑。
- 绑定不写入 Bot 会话，也不会让内置 Bot 运行时复用该 Key；Bots 空间和通知侧的 Bot 标记仍由各自数据源决定。
- 发信只归因已提交且结果里带 `mailId` 的记录；失败、结果未知、结果 JSON 缺失或 `mailId` 为空的历史请求不显示。
- 发信扫描有 1000 条上限；记录远超上限且真实命中在更早位置时不会显示。
- 读取审计只保留 `agent_access_audit` 的实际事件，接口上线前的历史读取没有补充归因。
- 只对带 `accountId` 的邮件条目显示读取归因；没有账号归属的本地条目返回空。
- 若 Key 已被物理删除（当前流程只撤销不删除），发信归因会退回「外部 Key」，不显示具体前缀。
