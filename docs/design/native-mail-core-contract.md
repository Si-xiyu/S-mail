# SMail Core ↔ SMail Server 对接契约

本文定义 Core 调用 SMail Server 的认证、接口、错误、删除时序和发信重试语义。Server 是独立进程，只面向 Core/受控网络；终端用户和外部 Agent 不直接访问。

## 1. 连接与认证

- Base URL：`SMARTMAIL_NATIVE_SERVER_BASE_URL`，例如 `http://10.0.0.12:8090`。
- 所有 `/internal/v1/native/**` 请求携带：
  ```http
  X-SMail-Server-Token: <SMARTMAIL_NATIVE_SERVER_TOKEN>
  ```
- 令牌缺失或错误返回 `401`：
  ```json
  {"code":"UNAUTHORIZED","message":"invalid server token"}
  ```
- 服务默认只监听受控网络；SMTP 端口与 HTTP 端口应分别做网络 ACL。Core 与 Server 使用独立令牌，不复用 Agent 插件令牌。
- 请求/响应均为 UTF-8 JSON；时间使用 ISO-8601 UTC 字符串，例如 `2026-01-02T03:04:05Z`。

## 2. 地址与内部 ID

- 原生邮箱地址格式：`<localPart>@<SMARTMAIL_NATIVE_MAIL_DOMAIN>`，统一转小写。
- `localPart` 允许 `a-z`、`0-9`、`.`、`_`、`-`，长度 1–64，不能以点开头/结尾，不能含连续点。
- 保留字：`postmaster`、`abuse`、`admin`、`root`、`mailer-daemon`、`no-reply`、`noreply`。
- **内部 ID 是 mailbox 的稳定身份。** 地址可复用，但每次创建都会分配新的内部 ID。
- Core 必须保存内部 ID，并在删除、读取、发信时使用内部 ID，不能只用地址定位。
- 服务端数据库通过 `native_mailbox_claim` 保证同一时刻只有一个活动邮箱占用某个地址。

## 3. 邮箱生命周期接口

### 3.1 创建邮箱

```http
POST /internal/v1/native/mailboxes
Content-Type: application/json

{"localPart":"review","displayName":"Review Agent"}
```

成功 `201`：

```json
{
  "id": "6f1c2b9e-6b1a-4c77-9f0c-2f8a7d3a1b21",
  "address": "review@smail.example",
  "localPart": "review",
  "displayName": "Review Agent",
  "status": "ACTIVE",
  "generation": 1,
  "createdAt": "2026-01-02T03:04:05Z",
  "deletedAt": null
}
```

- `generation` 是同一地址的创建代数；重建时递增。
- 地址已被活动邮箱占用：`409`
  ```json
  {"code":"ADDRESS_IN_USE","message":"address already has an active mailbox"}
  ```
- `localPart` 非法或保留：`400 {"code":"INVALID_LOCAL_PART",...}`。
- 重试语义：创建接口**不是**幂等的。Core 收到超时后应先按地址查询；若已存在且属于当前用户，复用该邮箱，不要盲目重试创建，否则会得到 `409`。

### 3.2 按地址查询

```http
GET /internal/v1/native/mailboxes?address=review%40smail.example
```

- 活动邮箱：`200`，结构同上。
- 不存在或已删除：`404 {"code":"MAILBOX_NOT_FOUND",...}`。
- 地址格式非法：`400`。
- 该接口只返回活动邮箱；删除后的地址不会返回旧 ID。

### 3.3 获取邮箱信息

```http
GET /internal/v1/native/mailboxes/{mailboxId}
```

- 活动：`200`。
- 已删除：`410`
  ```json
  {"code":"MAILBOX_DELETED","message":"mailbox has been permanently deleted",
   "mailboxId":"...","address":"review@smail.example","deletedAt":"..."}
  ```
- 正在删除：`409 {"code":"MAILBOX_DELETING","message":"deletion in progress, retry"}`。
- 从未存在：`404`。
- **旧 ID 的读取请求必须按 `410` 处理，不能回退到同地址的新邮箱。**

### 3.4 永久删除邮箱

```http
DELETE /internal/v1/native/mailboxes/{mailboxId}
Content-Type: application/json

{"confirmAddress":"review@smail.example"}
```

成功 `200`：

```json
{
  "id": "6f1c...",
  "address": "review@smail.example",
  "status": "DELETED",
  "alreadyDeleted": false,
  "deletedAt": "2026-01-02T03:10:00Z"
}
```

- 确认地址必须与内部 ID 对应的邮箱地址一致（忽略大小写）；不一致返回 `400 {"code":"ADDRESS_MISMATCH"}`，邮箱不受影响。
- 已删除的同一 ID 再次删除：`200`，`alreadyDeleted=true`，用于网络超时后的安全重试。
- 正在删除：服务端继续完成清理并返回 `200`；若清理仍失败，返回 `503 {"code":"DELETE_RETRY_REQUIRED"}`，Core 用同一 ID 重试。
- 旧 ID 删除**只按内部 ID**定位。即使同地址已重建为新邮箱，旧 ID 的删除也不会删除新邮箱。
- 服务端删除顺序：
  1. 标记 `DELETING`；
  2. 移除该 ID 对应的地址占用（只删 `mailbox_id = 旧ID` 的 claim）；
  3. 删除该邮箱的邮件、附件和磁盘目录；
  4. 标记 `DELETED`。
- 进程中断后，Server 启动时会继续清理 `DELETING` 邮箱；重复调用删除也会继续清理。
- 删除完成后，向该地址投递邮件会在 SMTP `RCPT TO` 阶段收到 `550 5.1.1 User unknown`。

### 3.5 Core 的删除时序（重要）

Core 应按以下顺序执行，保证 Key/审批不会在删除期间继续生效：

1. Core 校验用户对 `mailboxId` 的所有权，要求用户重新输入完整地址。
2. Core 在本地把该邮箱标记为 `DELETING`，**先关闭该邮箱的全部 API Key、取消所有待审批请求**，并拒绝新的读取/发信请求。失败关闭（fail closed）。
3. Core 调用 Server `DELETE`，携带内部 ID 和用户输入地址。
4. 只有收到 `200` 且 `status=DELETED` 后，Core 才在本地说删除完成、撤销 Key 记录并归档审批。若返回 `400/404/410/409/503`：
   - `400 ADDRESS_MISMATCH`：提示用户重新输入，不改变本地状态；
   - `404/410`：说明 Server 侧已不存在/已删除，Core 可完成本地清理；
   - `409/503`：保持 Key/审批失效，按同一 ID 重试删除。
5. 删除完成后，**不要复用旧内部 ID**。同地址再次创建会得到新 ID，Core 必须用新 ID 重新签发 Key；旧 Key 和旧审批永远失效。
6. Core 的「删除已完成」判定标准：Server 返回 `200 DELETED`，且对旧 ID 的 `GET` 返回 `410`。两者任一未满足都不应向用户展示删除完成。

## 4. 邮件读取接口

### 4.1 列出邮件

```http
GET /internal/v1/native/mailboxes/{mailboxId}/messages?limit=50&offset=0
```

- `limit` 1–100，默认 50；`offset` ≥ 0，默认 0。
- 已删除/正在删除：`410`/`409`，与邮箱读取一致。
- 返回按 `receivedAt` 降序：

```json
{
  "items": [{
    "id": "0d4e...",
    "from": {"address":"alice@gmail.com","name":"Alice"},
    "to": [{"address":"review@smail.example","name":""}],
    "subject": "Hello",
    "receivedAt": "2026-01-02T03:05:00Z",
    "sizeBytes": 12345,
    "hasAttachment": true,
    "preview": "Hi..."
  }],
  "total": 1,
  "limit": 50,
  "offset": 0
}
```

### 4.2 读取邮件全文

```http
GET /internal/v1/native/mailboxes/{mailboxId}/messages/{messageId}
```

```json
{
  "id": "0d4e...",
  "mailboxId": "6f1c...",
  "rfcMessageId": "<...@gmail.com>",
  "from": {"address":"alice@gmail.com","name":"Alice"},
  "to": [{"address":"review@smail.example"}],
  "cc": [],
  "subject": "Hello",
  "receivedAt": "2026-01-02T03:05:00Z",
  "sizeBytes": 12345,
  "text": "Hi...",
  "html": "<p>Hi...</p>",
  "attachments": [{
    "id": "9a7b...",
    "filename": "report.pdf",
    "contentType": "application/pdf",
    "sizeBytes": 9000,
    "inline": false
  }]
}
```

- 消息不属于该邮箱或已随邮箱删除：`404`。
- 读取不会修改已读状态；已读/星标由 Core 自己维护。

### 4.3 读取原文与附件

```http
GET /internal/v1/native/mailboxes/{mailboxId}/messages/{messageId}/raw
GET /internal/v1/native/mailboxes/{mailboxId}/messages/{messageId}/attachments/{attachmentId}
```

- 原文 `Content-Type: message/rfc822`；附件返回其原始 MIME 类型和字节流。
- 下载同样先校验 mailbox 状态和归属，旧 ID/旧消息不会串到新邮箱。

## 5. 发信接口

### 5.1 提交发信

```http
POST /internal/v1/native/mailboxes/{mailboxId}/messages
Content-Type: application/json
Idempotency-Key: <Core 生成的唯一键，建议 UUID>

{
  "to": ["bob@gmail.com"],
  "cc": [],
  "bcc": [],
  "subject": "Re: Hello",
  "text": "Thanks",
  "html": "<p>Thanks</p>",
  "attachments": [{
    "filename": "note.txt",
    "contentType": "text/plain",
    "contentBase64": "aGVsbG8="
  }],
  "inReplyTo": "<...@gmail.com>",
  "references": ["<...@gmail.com>"]
}
```

成功 `202`：

```json
{
  "submissionId": "d1e2...",
  "mailboxId": "6f1c...",
  "status": "QUEUED",
  "recipientResults": [
    {"address": "bob@gmail.com", "status": "PENDING", "lastError": null}
  ],
  "rfcMessageId": "<...@smail.example>",
  "submittedAt": "2026-01-02T03:20:00Z"
}
```

- **`202` 只表示 Server 已接收提交，不表示已送达。** 实际结果通过 5.2 查询。
- `Idempotency-Key` 相同且邮箱相同：返回第一次创建的 submission（`202` 或当前状态），不会重复发送。建议 Core 对同一审批固定使用一个 Key。
- 未带 Key：每次请求创建新 submission；Core 应在超时后先查询该邮箱的 submissions，避免重复发送。
- 邮箱不存在/已删除/正在删除：`404`/`410`/`409`。
- 收件人为空、地址非法、附件数量超限：`400`，不会创建 submission；正文/请求体/附件总量超过大小上限：`413 MESSAGE_TOO_LARGE`。
- 发件地址固定为该原生邮箱地址；Core 不能通过请求覆盖 `From`。
- 附件以 base64 内联提交；请求体、构建后的 `.eml` 和附件总量都受 `SMARTMAIL_NATIVE_MAX_MESSAGE_BYTES` 约束，超出返回 `413 {"code":"MESSAGE_TOO_LARGE"}`。
- V1 的提交接口要求带 `Content-Length`；`Transfer-Encoding: chunked` 返回 `413 MESSAGE_TOO_LARGE`，Core 应使用普通 JSON 请求体。
- 只接受单个 mailbox 地址；RFC 邮件组会被拒绝，避免绕过实际收件人数上限。
- 同一 submission 的 SMTP 投递采用**至少一次**语义：连接在 DATA 后中断时可能重复投递。Core 不应在未查询状态前重新提交；重复投递由对端按 `Message-ID` 处理。

### 5.2 查询提交/送达状态

```http
GET /internal/v1/native/mailboxes/{mailboxId}/submissions/{submissionId}
```

```json
{
  "submissionId": "d1e2...",
  "mailboxId": "6f1c...",
  "status": "DELIVERED",
  "recipients": ["bob@gmail.com"],
  "recipientResults": [
    {"address": "bob@gmail.com", "status": "DELIVERED", "lastError": null}
  ],
  "attempts": 1,
  "lastError": null,
  "rfcMessageId": "<...@smail.example>",
  "submittedAt": "2026-01-02T03:20:00Z",
  "updatedAt": "2026-01-02T03:20:03Z",
  "deliveredAt": "2026-01-02T03:20:03Z"
}
```

状态：

| 状态 | 含义 | Core 行为 |
| --- | --- | --- |
| `QUEUED` | 已接收，等待投递或等待重试 | 显示“发送中”，可轮询 |
| `DELIVERING` | Worker 正在投递；进程中断或租约过期后会回到 `QUEUED` | 继续轮询，不要重复提交 |
| `DELIVERED` | 全部收件人均被 SMTP 对端接受（2xx），不保证进入收件箱 | 显示“已提交/已送达 SMTP”，不要承诺已读 |
| `PARTIAL` | 部分收件人 2xx、部分永久失败 | 按 `recipientResults` 展示成功/失败；不要自动整封重发 |
| `FAILED` | 无收件人送达，永久失败或重试耗尽 | 显示失败原因，允许用户重新审批/重新提交 |

- 永久失败（5xx）只把该收件人标为 `FAILED`，其他收件人继续尝试；临时失败（4xx/网络）按配置重试，已 `DELIVERED` 的收件人不会重复发送。
- `recipientResults` 是 Server 对每个 envelope 收件人的最终/当前状态；整体状态由它汇总。
- 永久失败、临时失败和租约恢复语义见 `SMARTMAIL_NATIVE_DELIVERY_*` 配置。
- `503`/超时后重试查询时使用相同 `mailboxId + submissionId`；旧邮箱删除后查询返回 `410`。

### 5.3 列出 submissions

```http
GET /internal/v1/native/mailboxes/{mailboxId}/submissions?limit=50&offset=0
```

用于 Core 在提交超时后对账。返回结构同列表，按 `submittedAt` 降序。

## 6. 错误码汇总

| HTTP | code | 场景 |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | 字段缺失、格式错误 |
| 400 | `INVALID_LOCAL_PART` | localPart 非法或保留 |
| 400 | `ADDRESS_MISMATCH` | 删除确认地址不一致 |
| 400 | `INVALID_RECIPIENT` | 收件人地址非法 |
| 401 | `UNAUTHORIZED` | 内部令牌缺失/错误 |
| 404 | `MAILBOX_NOT_FOUND` | 地址或内部 ID 从未存在 |
| 404 | `MESSAGE_NOT_FOUND` | 邮件/附件不属于该邮箱 |
| 404 | `SUBMISSION_NOT_FOUND` | submission 不属于该邮箱或不存在 |
| 409 | `ADDRESS_IN_USE` | 活动地址冲突 |
| 409 | `MAILBOX_DELETING` | 删除进行中，稍后重试 |
| 409 | `MAILBOX_NOT_ACTIVE` | 邮箱处于不可读取状态 |
| 410 | `MAILBOX_DELETED` | 内部 ID 已永久删除 |
| 413 | `MESSAGE_TOO_LARGE` | 超过邮件大小限制 |
| 503 | `DELETE_RETRY_REQUIRED` | 清理未完成，用同一 ID 重试 |

## 7. 安全与运行约束

- Server 的 HTTP 接口只允许 Core 所在网络访问；SMTP 25 端口对公网开放，但只接受本项目域名的活动地址，不转发第三方邮件（非开放中继）。
- SMTP 收件上限、附件数量/大小、`localPart` 规则均由配置控制。
- 删除只按内部 ID + 确认地址执行；任何路径都不允许用地址直接删除。
- 生产环境必须以 HTTPS 或受控内网传输 Core↔Server；SMTP 入站建议配置 STARTTLS（`SMARTMAIL_NATIVE_SMTP_TLS_*`）或前置 MTA。
- Relay 配置账号密码时，`SMARTMAIL_NATIVE_RELAY_STARTTLS_REQUIRED=true`（默认）要求 STARTTLS 成功后才认证/发信；使用隐式 TLS 端口时设 `SMARTMAIL_NATIVE_RELAY_SSL=true`。
- Server 默认只接受 `SMARTMAIL_NATIVE_MAIL_DOMAIN` 下的活动地址，不转发第三方邮件。
- 审计日志、Key/审批的最终撤销由 Core 负责；Server 只记录邮箱生命周期和投递状态。
- 当前删除等待与投递守卫是 Server 进程内的；同一数据库/存储目录应只运行一个 Server 实例。多实例部署需要外部租约或基于数据库行的互斥扩展。
