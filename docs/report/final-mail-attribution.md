# 终验清单第 10 项：邮件头外部 Key 归因（现有数据部分）

## 范围

本轮只做终验清单第 10 项「邮件头能看出由哪个 Bot、经哪把 Key 使用」中现有数据能支持的部分：在一封真实邮件的详情头部，显示实际调用过 SMail Core 的外部 Key 及其真实操作。

明确不做：

- 不新增或修改 Bot 配置，不新增 Bot→Key 的持久关系，也不按邮箱里唯一一把 Key 猜测归属。
- 不做全局存储迁移，不修改 `AgentMailPage.vue` 和分页文件，不改动现有邮件列表行为。
- 不显示完整 Key，不返回跨账号记录，不从 Key 名称推断 Bot。

Bot 归因仍是缺口：当前数据库只记录 Key（`agent_api_key`）、读取审计（`agent_access_audit`）和发信请求（`agent_send_request`），没有 Bot 与 Key 或邮件的持久关联，因此本接口只标注「外部 Key」，不显示 Bot。

## 数据来源与匹配规则

新增只读接口：

```
GET /api/v1/mailbox/items/{itemId}/key-attribution
```

匹配分两类，均由后端按当前登录用户做归属校验：

1. 读取：`agent_access_audit` 中 `action=READ_DETAIL`、`decision=ALLOW`，`user_id=当前用户`，`mailbox_id=item.accountId`，且 `resource` 精确等于 `mailbox:ACCOUNT:<accountId>/item:<itemId>` 或 `mailbox:NATIVE:<accountId>/item:<itemId>`。`AgentMailReadService` 在成功读取时写 `ALLOW`，无读取权限或邮箱不匹配时写 `DENY`；拒绝事件已在通知中展示，不进入详情归因。
2. 发信：邮件位于 `SENT` 文件夹时，按 `user_id=当前用户`、`mailbox_id=item.accountId`、`status=SUBMITTED` 分页扫描 `agent_send_request`，在 Java 中解析 `result_json` 并对 `mailId` 做完全相等校验。扫描以固定批次推进，直到收集够真实命中、记录用完或达到上限；不使用 `LIKE` 粗筛，避免同前缀 `mailId` 在排序后把真实命中挤出首批。

其他约束：

- 条目先加载 `mailbox_item` 并校验 `user_id`，其他账号的 item 返回 `404`。
- 没有账号归属的本地条目、或从未被外部 Key 读取/发送的邮件返回 `entries=[]`，界面显示「无归因记录」。
- 返回的 `maskedKey` 固定截断为前缀前 8 个字符加 `...`；即使输入是完整 Key 也不会回显全文。
- 返回字段只有 `operation`、`maskedKey`、`occurredAt`；不返回拒绝原因、Key 名称或其他非必要字段，也没有 Bot 字段。
- 发信扫描每次取 50 条、最多扫描 1000 条，收集到足够的真实命中或记录用完即停止；超出扫描上限的极老记录不会归因，属于有界扫描的已知限制。

## 改动

后端：

- `backend/src/main/java/com/smartmail/agentkey/dto/MailItemKeyAttributionResponse.java`：只读响应。
- `backend/src/main/java/com/smartmail/agentkey/mapper/AgentAccessAuditMapper.java`：按用户、邮箱、精确 resource 和 `decision=ALLOW` 查询 `READ_DETAIL`。
- `backend/src/main/java/com/smartmail/agent/mapper/AgentSendRequestMapper.java`：按用户、邮箱和 `SUBMITTED` 状态分页扫描发信记录，交由 Java 做 `mailId` 精确校验。
- `backend/src/main/java/com/smartmail/agentkey/service/MailItemKeyAttributionService.java`：归属校验、有界分批发信扫描、Key 掩码和归因排序。
- `backend/src/main/java/com/smartmail/agentkey/controller/MailItemKeyAttributionController.java`：工作台只读端点。

前端：

- `frontend/src/types/mail.ts`：新增 `MailItemKeyAttribution` 和 `MailKeyAttributionEntry`。
- `frontend/src/api/client.ts`：新增 `getMailItemKeyAttribution`。
- `frontend/src/views/agent-mail/AgentMailThread.vue`：在邮件头显示 Key 归因；支持加载、无记录、读取失败、读取/发信操作和多条计数；不出现 Bot 推断。

文档：

- `docs/api/frontend-api.md`：补充端点、响应和匹配规则。

## 验证

- `mvn -q -Dtest=MailItemKeyAttributionApiTest test`：通过。覆盖允许读取、无读取权限的 DENY 不进入详情归因、精确 item、同一邮箱其他邮件为空、无账号条目为空、跨账号 `404`、未登录 `401`、发信 `mailId` 完全匹配、其他账号发信记录隔离、响应不含完整 Key 和非必要字段，以及 55 条同前缀发信记录排在真实命中之前时仍能分批扫描到真实命中。
- `mvn -q test`：全量后端测试通过（0 failure、0 error、0 skipped）。
- `npm run test`：17 个测试文件、104 项全部通过；`frontend/src/__tests__/AgentMailThread.spec.ts` 6 项；未修改的 `AgentMailPage.spec.ts` 仍通过。
- `npm run build`：`vue-tsc -b` 与 `vite build` 成功。esbuild 在沙箱内需要更宽的进程与临时目录权限，构建时改用工作区临时目录完成；产物在已忽略的 `dist/`，未入库。

## 缺口

- 没有 Bot→Key 或 Bot→邮件持久关系，无法显示具体 Bot；本次不猜测。
- 发信只归因已提交且结果里带 `mailId` 的记录；失败、结果未知、结果 JSON 缺失或 `mailId` 为空的历史请求不显示。
- 读取审计只保留 `agent_access_audit` 的实际事件，接口上线前的历史读取没有补充归因。
- 只对带 `accountId` 的邮件条目显示读取归因；没有账号归属的本地条目返回空。
- 审批的最终发信 Key 通过发信记录的 `key_id` 读取前缀；若 Key 已被物理删除（当前流程只撤销不删除）则退回「外部 Key」，不显示具体前缀。
- 发信扫描有 1000 条上限；记录远超上限且真实命中在更早位置时不会显示。
