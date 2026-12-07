# 原生邮箱 Core 集成契约与工作台样例

本文定义 A05.1／A05.3／A05.4 在 Core 侧的邮箱身份、Core↔SMail Server 调用、删除时序、Key／审批失效钩子和共享数据库迁移。Server 接口本身见 [Core 对接契约](./native-mail-core-contract.md)（位于 `dev/server`，本分支集成时一并带入）。产品规则以 [CONTEXT.md](../../CONTEXT.md) 为准，WBS 见[开发计划](../../开发计划.md)。

## 1. 身份模型

| 概念 | 存放位置 | 说明 |
| --- | --- | --- |
| Core 邮箱 ID | `mail_account.id`，同时等于 `native_mailbox.id` | 工作台、Key、审批、邮箱条目统一使用该 ID（下称 `accountId`）。 |
| Server 内部 ID | `native_mailbox.server_mailbox_id`（UUID） | 只在 Core→Server 调用中使用，不返回给工作台用户；删除、读取、发信都以它定位。 |
| 创建代数 | `native_mailbox.server_generation` | 来自 Server 的 `generation`。同地址重建时递增。 |
| 地址占用 | `native_mailbox.active_address` | 非空时唯一。`PENDING/ACTIVE/DELETING` 写地址，`FAILED/DELETED` 置 `NULL`。 |
| 删除墓碑 | `native_mailbox` 中 `status=DELETED` 的行 | 保留旧 Core ID、Server ID、地址和删除时间；旧 ID 查询返回 `410`，但不会影响同地址新邮箱。 |

**规则**

1. 每次创建都新建 `mail_account` + `native_mailbox` 行，因此同地址重建得到新的 Core 邮箱 ID 和新的 Server ID。旧 Key、旧审批、旧邮箱条目 ID 永远指向旧身份。
2. `native_mailbox.id` 不使用独立自增序列，而是显式取 `mail_account.id`；删除完成后保留墓碑行，故旧 ID 不会复用。
3. 外部邮箱（Gmail/QQ/通用 IMAP）继续只使用 `mail_account.id`；原生邮箱额外有 `native_mailbox` 元数据。Key／审批只需要 `account_id`，不需要区分供应商。
4. 服务端生成的地址必须与 `localPart@SMARTMAIL_NATIVE_MAIL_DOMAIN` 一致；Core 统一转小写保存。

## 2. Core 对外 REST（工作台／外部 Agent）

所有接口要求登录态（与现有 `/api/v1/mail-accounts` 相同）。外部 Agent 的 Key 调用由 A03.3 在其统一入口校验 Key，再复用同一业务服务。

### 2.1 创建原生邮箱

```http
POST /api/v1/native-mailboxes
Content-Type: application/json

{"localPart":"review","displayName":"Review Agent"}
```

成功 `200`：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "id": 12,
    "accountId": 12,
    "address": "review@smail.example",
    "localPart": "review",
    "displayName": "Review Agent",
    "generation": 1,
    "status": "ACTIVE",
    "createdAt": "2026-01-02T03:04:05Z",
    "deletedAt": null
  }
}
```

冲突／重试：

- 地址已被本用户活动邮箱占用：`409`，`data` 为空，消息说明地址已被占用。
- 同一请求超时后重试：Core 发现本用户同地址 `PENDING` 行会复用该行，先按地址向 Server 查询，已存在则接管为 `ACTIVE`，不会重复创建。
- Server 返回 `400 INVALID_LOCAL_PART`：删除本次本地占位行并返回 `400`。
- Server 不可达且无法确认是否已创建：保留 `PENDING` 行并返回 `503`；用户可用同一 `localPart` 重试。

### 2.2 列表与详情

```http
GET /api/v1/native-mailboxes
GET /api/v1/native-mailboxes/{id}
```

列表返回当前用户的 `PENDING/ACTIVE/DELETING` 邮箱（墓碑不出现在列表）。详情对 `DELETED` 返回 `410`，对他人邮箱返回 `404`，避免泄露存在性。

### 2.3 同步、读取、附件、发信

原生邮箱同步后与外部邮箱共用现有工作台读取路径：

```http
POST /api/v1/mail-accounts/{accountId}/sync

GET /api/v1/mailbox?folder=INBOX&page=1&pageSize=20
GET /api/v1/workspace/items?...                     # 现有工作台列表接口
GET /api/v1/mails/{mailId}                          # 正文与附件元数据
GET /api/v1/attachments/{attachmentId}/download     # 附件字节

POST /api/v1/mails
{
  "accountId": 12,
  "to": ["friend@gmail.com"],
  "subject": "Hello",
  "contentText": "Hi",
  "pendingAttachmentIds": [7]
}
```

- 同步由 Core 调 Server 的 `GET .../messages`、`.../raw` 和（超大邮件时）`.../attachments/{id}`，把邮件落到现有 `mail_message/mailbox_item/mail_attachment`，因此搜索、分类、归档、AI 分析和附件权限都沿用现有实现。
- 原生邮箱的已读／星标只由 Core 维护（Server 不保存已读状态），`PATCH /api/v1/mailbox/items/{itemId}/read` 不访问 Server。
- 发信由 Core 调 `POST .../messages`（带 `Idempotency-Key`）。`202 QUEUED` 只表示 Server 已接收，工作台把收件人放在 `delivery.submitted`，不承诺已送达。

### 2.4 查询原生发信投递状态

```http
GET /api/v1/native-mailboxes/{id}/messages/{mailId}/delivery
```

返回该封本地发件邮件对应的 Server submission 当前状态（`QUEUED/DELIVERING/DELIVERED/PARTIAL/FAILED`）和逐收件人结果。查询时向 Server 刷新并回写 `native_submission`。

### 2.5 永久删除

```http
DELETE /api/v1/native-mailboxes/{id}
Content-Type: application/json

{"confirmAddress":"review@smail.example"}
```

成功 `200`：

```json
{
  "code": 0,
  "data": {
    "id": 12,
    "address": "review@smail.example",
    "status": "DELETED",
    "alreadyDeleted": false,
    "revokedKeys": 2,
    "cancelledApprovals": 1,
    "deletedAt": "2026-01-02T03:10:00Z"
  }
}
```

- 确认地址必须与本地邮箱地址完全一致（忽略首尾空白和大小写）；不一致返回 `400`，此时**不改变任何状态**。
- 确认正确后先把本地邮箱置为 `DELETING`、隐藏邮箱条目、撤销全部 Key、取消待审批，再调用 Server。此后读取／发信立即失败关闭。
- Server 返回 `200 DELETED` 且对旧 Server ID 的 `GET` 返回 `410` 后，Core 才清除邮件、附件、本地映射并标记 `DELETED`。
- Server 返回 `503 DELETE_RETRY_REQUIRED`、`409 MAILBOX_DELETING`、网络超时或 `5xx` 时保留 `DELETING`，返回 `503`；用户再次调用同一接口即用同一 Server ID 重试。重复调用是安全的。
- 已 `DELETED` 的旧 ID 再次删除：返回 `alreadyDeleted=true`，用于超时后的安全重试。
- 删除开始后，即使 Server 已删除而同地址已重建为新邮箱，旧 ID 的删除、读取、Key 都只作用于旧身份。

### 2.6 同地址重建

删除完成后再次调用 `POST /api/v1/native-mailboxes` 使用同一 `localPart`：

- Server 返回新的 UUID、`generation` 递增；
- Core 新建 `mail_account/native_mailbox` 行，新邮箱初始为空；
- 旧 `GET /api/v1/native-mailboxes/{oldId}` 仍返回 `410`；
- 旧 Key 与旧审批指向旧 `account_id`，继续失效；新 Key 必须对新 `account_id` 签发。

## 3. Core→Server 客户端

`NativeServerClient` 只使用 [Core 对接契约](./native-mail-core-contract.md) 的 `/internal/v1/native/**`，所有请求带 `X-SMail-Server-Token`。配置：

| 环境变量 | 说明 |
| --- | --- |
| `SMARTMAIL_NATIVE_SERVER_BASE_URL` | 例如 `http://127.0.0.1:8090`；为空时原生邮箱接口返回“未配置”。 |
| `SMARTMAIL_NATIVE_SERVER_TOKEN` | Core 与 Server 共享的内部令牌，必须与 `SMARTMAIL_NATIVE_SERVER_TOKEN`（Server 侧）一致。 |
| `SMARTMAIL_NATIVE_MAIL_DOMAIN` | 原生邮箱域名，例如 `smail.example`。 |
| `SMARTMAIL_NATIVE_CONNECT_TIMEOUT_MS` / `SMARTMAIL_NATIVE_READ_TIMEOUT_MS` | HTTP 连接／读取超时，默认 3000／15000。 |
| `SMARTMAIL_NATIVE_MAX_RAW_BYTES` | 直接拉取原文的上限，默认 20 MiB；超过时改用详情＋附件接口拼装。 |

客户端把 Server 的 `{code,message}` 转成 `NativeServerException(status, code, retryable)`：

| HTTP | 处理 |
| --- | --- |
| `400 ADDRESS_MISMATCH` | 删除失败但不改变本地状态（仅当本地地址与服务端不一致的异常情况）。 |
| `404/410` | 视为服务端已不存在；删除流程可完成本地清理。 |
| `409 MAILBOX_DELETING` / `503 DELETE_RETRY_REQUIRED` | 保留 `DELETING`，同一 Server ID 重试。 |
| `401/403` | 配置错误，不重试，记录告警。 |
| 连接超时／5xx | 创建时先按地址查询再决定；删除时保留 `DELETING` 重试；发信时先查询 submissions 再决定是否重复提交。 |

## 4. Key／审批失效钩子（跨组契约）

A03／A04 的存储和接口由各自工作包实现，A05.3 只依赖稳定的失效钩子：

```java
public interface MailboxAuthorityHook {
    CloseResult close(long accountId); // 必须在删除开始前完成；失败则删除保持 DELETING
    record CloseResult(int revokedKeys, int cancelledApprovals) { }
}
```

Core 内置 `JdbcKeyApprovalHook`，在检测到下列表时执行（组内也可提供自己的 `MailboxAuthorityHook` Bean）：

```sql
-- A03：每把 Key 绑定一个 account_id，撤销只改状态并保留审计
UPDATE mail_api_key
   SET status = 'REVOKED', revoked_at = CURRENT_TIMESTAMP
 WHERE account_id = ? AND status <> 'REVOKED';

-- A04：待审批与已批准未执行的请求全部取消
UPDATE mail_send_approval
   SET status = 'CANCELLED', updated_at = CURRENT_TIMESTAMP
 WHERE account_id = ? AND status IN ('PENDING', 'APPROVED');
```

约定：

1. 列名固定为 `account_id`、`status`、`revoked_at`、`updated_at`；表名固定为 `mail_api_key`、`mail_send_approval`。A03／A04 可用自己的实体，只要满足该契约。
2. 钩子必须幂等；重复删除、失败重试会再次调用。
3. 执行侧必须二次校验：Key 状态为 `ACTIVE`、目标邮箱仍为 `ACTIVE`，审批状态为 `APPROVED`；读取 API 对 `DELETING/DELETED` 邮箱一律拒绝。Core 提供 `NativeMailboxGuard.requireReadable(accountId)` / `requireSendable(accountId)` 供 A03.3／A04.2 复用。
4. Delete 返回的 `revokedKeys/cancelledApprovals` 是本次钩子统计；未知实现返回 0，不阻塞删除。

## 5. 共享数据库迁移

| 文件 | 用途 | 执行时机 |
| --- | --- | --- |
| `db/mysql/01_schema.sql` | 全新安装（已包含原生邮箱与 submission 表） | 新库一次 |
| `db/mysql/03_mail_accounts.sql` | 旧库补多账号表 | 旧库一次 |
| `db/mysql/04_native_mail.sql` | 旧库增量升级：`native_mailbox`、`native_submission` | 旧库在 03 后一次 |
| `db/mysql/05_*.sql` | 预留 A03 Key 表 | A03 提交时新增 |
| `db/mysql/06_*.sql` | 预留 A04 审批表 | A04 提交时新增 |
| `schema.sql` | H2 开发库，自动初始化 | 开发启动 |

升级脚本只新增表和索引，不改动 `mail_account`、`mail_message`、`mailbox_item`、`mail_attachment`、`mail_provider_message` 的既有列，已有邮箱连接、凭据密文、邮件映射和附件记录原样保留。MySQL 8 的 `ADD COLUMN` 不支持 `IF NOT EXISTS`，脚本按“旧库执行一次”管理；重复执行前先核对表结构。

## 6. 工作台接入样例（TypeScript）

```ts
// 创建
const created = await http.post('/native-mailboxes', { localPart: 'review', displayName: 'Review Agent' });
const accountId = created.data.data.accountId;

// 同步后按账号读取统一工作台
await http.post(`/mail-accounts/${accountId}/sync`);
const list = await http.get('/mailbox', { params: { folder: 'INBOX', page: 1, pageSize: 20 } });

// 用该邮箱身份发信
await http.post('/mails', {
  accountId,
  to: ['friend@gmail.com'],
  subject: 'Hello',
  contentText: 'Hi',
});

// 查询投递状态
const delivery = await http.get(`/native-mailboxes/${created.data.data.id}/messages/${mailId}/delivery`);

// 永久删除：要求用户重新输入完整地址，前端原样提交
await http.delete(`/native-mailboxes/${created.data.data.id}`, {
  data: { confirmAddress: userInput },
});
```

错误提示建议：

- `409`：地址已被占用或正在创建；提示更换 `localPart` 或对 `PENDING` 行重试。
- `400 ADDRESS_MISMATCH`：确认地址不匹配，邮箱未受影响；让用户重新输入。
- `503`：删除／创建未完成，保留当前界面并提供“重试”按钮，不要新建第二个邮箱。

## 7. 验证边界

- 本分支用进程内 HTTP 替身覆盖 Core→Server 的创建、查询、读取、附件、发信、删除和错误映射；删除重建与 Key／审批钩子用可断言测试替身覆盖。
- 真实 Server 回环联调在独立集成分支接入 `dev/server` 已验收提交后执行；证据写入[实施与验收记录](./unified-inbox.md)。
- 无真实项目域名、公网 25 端口和授权 Gmail／QQ 账号时，公网互投与真实 `550` 只能记录为待复验项，不用本机结果替代。
