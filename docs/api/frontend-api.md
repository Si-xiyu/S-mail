# SMail 前端 API

本文记录当前 Spring Boot 提供的接口。路径以 `/api/v1` 为统一前缀。前端的请求适配和类型定义见 [client.ts](../../frontend/src/api/client.ts) 与 [mail.ts](../../frontend/src/types/mail.ts)，后端运行时可在 `/swagger-ui.html` 查阅完整接口。目标能力见 [CONTEXT.md](../../CONTEXT.md)。原生邮箱自助管理仍属于产品计划；邮箱级 Key 与外部读取已提供，见 [Agent Key 与外部读取 API](agent-api.md)。

## 请求约定

当前业务请求携带用户会话 `Authorization: Bearer <token>`。注册与登录返回 `token`、`userId`、`email`、`username`，前端把 token 存于浏览器 `localStorage` 的 `smartmail_token`。

JSON 业务响应以 `{ "code": 0, "message": "success", "data": ... }` 包装，`code: 0` 表示请求成功。业务错误返回 HTTP 状态与业务 `code`。分页的 `data` 包含 `records`、`total`、`page`、`pageSize`，页码从 1 开始。附件下载成功时返回文件内容。日期时间查看各 DTO，邮件相关时间和轮询游标使用无时区偏移的本地日期时间。

## 用户、列表和查询

下表及其后的路径均省略 `/api/v1` 前缀。

| 方法与路径 | 请求与用途 |
| --- | --- |
| `POST /auth/register` | 提交 `email`、`username`、`password` 注册并返回会话信息 |
| `POST /auth/login` | 提交 `email`、`password` 登录 |
| `POST /auth/refresh`、`POST /auth/logout` | 刷新有效会话或注销 |
| `GET /users/me`、`PATCH /users/me` | 读取资料或更新 `username` |
| `POST /users/me/password` | 更新账户密码 |
| `GET /mailbox` | 基础文件夹列表，使用 `folder`、`accountId`、`page`、`pageSize`；`accountId` 将结果限制在一个邮箱内 |
| `GET /mailbox/agent-inbox` | Agent Mail「All」聚合收件箱：一条服务端查询返回当前页与准确 `total`，按 `received_at`、`itemId` 倒序，作用域为当前用户 ACTIVE 原生地址的 `INBOX`；可选 `accountId` 只取一个地址，`pageSize` 上限 50，空页仍返回总数 |
| `GET /mailbox/search` | 按 `keyword`、`sender`、`folder`、`categoryId`、`read`、`starred`、`dateFrom`、`dateTo`、`accountId` 查询，返回分页结果 |
| `GET /workspace/views` | Workspace 导航的视图、文件夹和分类计数 |
| `GET /workspace/mail-items` | 按 `view`、`categoryId`、`keyword`、`accountId`、`page`、`pageSize` 读取工作台列表 |
| `GET /workspace/mail-items/{itemId}` | 返回带分析摘要的邮件详情，可传 `accountId` 校验邮箱范围 |
| `GET /notifications/poll` | 可传上次返回的 `cursor` 为 `since`，查询新邮件统计及未读计数 |

基础文件夹包括 `INBOX`、`SENT`、`DRAFTS`、`TRASH`、`JUNK`。星标可用搜索或 Workspace 视图读取。前端草稿存在浏览器中。

## 邮件和附件

邮件原文使用 `mailId`，用户邮箱中的条目使用 `itemId`。站内发信按已注册用户地址投递，通过已连接账号发信时由对应服务商提交。

| 方法与路径 | 请求与用途 |
| --- | --- |
| `POST /mails`、`POST /mails/send` | `to`、`subject`、`contentText` 必填，可提交 `cc`、`bcc`、`contentHtml`、`pendingAttachmentIds`、`parentMailId`、`accountId` |
| `GET /mails/{mailId}`、`GET /mails/items/{itemId}` | 读取基础邮件详情，可传 `accountId` 校验邮箱范围 |
| `GET /mails/{mailId}/thread`、`GET /mails/{mailId}/path` | 读取可见会话或回复路径，可传 `accountId` 校验邮箱范围并截断跨邮箱消息 |
| `POST /compose/attachments` | 上传 `multipart/form-data` 的 `file`，返回待绑定附件 ID |
| `DELETE /compose/attachments/{pendingAttachmentId}` | 移除待绑定附件 |
| `GET /attachments/{id}/download` | 下载当前用户有权访问的附件，可传 `accountId` 校验所属邮箱 |
| `PATCH /mailbox/items/{itemId}/read`、`PATCH /mailbox/items/{itemId}/star` | 提交 `read` 或 `starred` 更新单封状态 |
| `POST /mailbox/items/{itemId}/move`、`DELETE /mailbox/items/{itemId}` | 提交 `folder` 移动条目，或删除条目 |
| `PATCH /mailbox/items/{itemId}/category`、`DELETE /mailbox/items/{itemId}/categories/{categoryId}` | 分配或移除分类 |
| `GET /mailbox/items/{itemId}/key-attribution` | 只读查看一封邮件的真实外部 Key 使用归因；只返回当前用户同一邮箱内、精确指向该 item 的读取审计和精确匹配的发信记录 |
| `POST /mailbox/items/batch/read`、`POST /mailbox/items/batch/star`、`POST /mailbox/items/batch/delete`、`POST /mailbox/items/batch/move` | 共用 `itemIds`，按操作补充 `read`、`starred`、`folder` |
| `GET /categories`、`POST /categories`、`PATCH /categories/{categoryId}`、`DELETE /categories/{categoryId}` | 管理个人分类 |

发送响应中的 `data` 形如：

```json
{
  "mailId": 14,
  "messageNo": "SM-example",
  "delivery": {
    "delivered": ["teacher@smartmail.local"],
    "failed": ["unknown@smartmail.local"]
  }
}
```

请求成功时仍可能有未投递地址，应用应读取 `delivery` 反馈实际结果。`delivery.submitted` 表示服务商已接收发送提交，实际送达由收件方确认。

## 邮箱账号与来源

这里的邮箱账号指 `mail_account` 中的邮箱身份。`provider` 取 `GMAIL`、`QQ`、`PROJECT`、`CUSTOM` 或 `NATIVE`。`PROJECT` 需要先在外部邮件设施开通，移除连接会保留本地导入的邮件条目。`QQ` 继续接受邮箱授权码并自动使用 QQ 预设服务器；`CUSTOM` 用于任意 IMAP/SMTP 配置，连接前可以单独测试收信和发信；`NATIVE` 由原生邮箱创建接口产生。完整字段、迁移和样例见[第三方邮箱 Provider 契约](./mail-provider-contract.md)。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /mail-accounts` | 列出当前用户的邮箱账号、连接状态、上次同步、同步错误和非敏感连接配置 |
| `POST /mail-accounts/test` | 绑定前测试 IMAP/SMTP 连接，返回两侧结果和发现的文件夹，不创建账号 |
| `POST /mail-accounts` | 连接 `QQ`、`PROJECT` 或 `CUSTOM`，成功返回 `{ "id": 42 }`；后两者可带 `preset`、主机、端口和 TLS 字段 |
| `POST /mail-accounts/gmail/authorize` | 创建浏览器会话绑定的 OAuth 流程，返回跳转 URL |
| `GET /mail-accounts/gmail/callback` | Google 回调，处理授权后进入邮箱工作台 |
| `POST /mail-accounts/{id}/sync` | 手动同步有权访问的连接账号，返回 `{ "imported": n }` |
| `DELETE /mail-accounts/{id}` | 断开连接并清除本地凭据。Gmail 连接还会尝试远端撤销授权 |

邮件列表和详情提供 `accountId`、`accountEmail`。工作台列表、邮箱搜索、邮件详情、会话、回复路径和附件下载支持传入 `accountId`，并拒绝该邮箱范围外的条目。不传 `accountId` 时保留用户级工作台读取；传入时附件与详情对不存在和无权访问统一返回 404。`/workspace/views` 的导航计数目前仍是用户级汇总，不等同于某个邮箱的计数。发送接口可传 `accountId` 选择身份，外部回复在未指定身份时使用原邮件账号。

## Agent Key 与外部读取

面向外部 Agent 的邮箱级 Key、读取 REST API、审批校验和撤销入口见 [Agent Key 与外部读取 API](agent-api.md)。外部 Agent 读取路径使用 `/api/v1/agent-api`，避免与内置 Agent 的 `/api/v1/agent` 冲突。工作台通过 `/api/v1/mailboxes/{mailboxType}/{mailboxId}/agent-keys` 管理 Key；路径中的邮箱必须属于当前用户。

## 原生邮箱

原生邮箱复用 `mail_account.id` 作为工作台 `accountId`，因此同步、列表、详情、附件、发信和 Key 接口与已连接邮箱一致。完整字段和删除时序见[原生邮箱 Core 集成契约](../design/native-mailbox-core-integration.md)。

| 方法与路径 | 用途 |
| --- | --- |
| `POST /native-mailboxes` | 提交 `localPart`、可选 `displayName` 创建原生邮箱；`409` 表示地址占用，`503` 表示创建结果未确认、可用同一地址重试 |
| `GET /native-mailboxes` | 列出当前用户的 `PENDING/ACTIVE/DELETING` 原生邮箱 |
| `GET /native-mailboxes/{id}` | 读取邮箱信息；`DELETED` 返回 `410` |
| `DELETE /native-mailboxes/{id}` | 提交 `confirmAddress` 永久删除；地址不一致返回 `400`，未完成返回 `503`，可用同一 ID 重试 |
| `POST /native-mailboxes/{id}/sync` | 从 SMail Server 同步新邮件到统一收件箱 |
| `GET /native-mailboxes/{id}/messages/{mailId}/delivery` | 查询该封发件邮件对应的 Server 投递状态 |

删除成功返回 `revokedKeyCount`、`cancelledApprovalCount`、`purgedMailCount` 和 `alreadyDeleted`。删除开始的邮箱对读取和发信失败关闭；同址重建会得到新的 `id/accountId`。`POST /mails` 和 `GET /workspace/mail-items?accountId=` 继续用于原生邮箱收发。

## Agent 发信审批

工作台通过下列接口查看和处置 Agent 的逐封发信请求。外部 Agent 的 Key 校验与发信接口见 [Agent 发信与审批 API](./agent-send-approval.md)。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /agent/approvals` | 审批列表，可传 `mailboxId`、`status`、`page`、`pageSize` |
| `GET /agent/approvals/{requestId}` | 审批详情、收件人、正文与附件元数据 |
| `POST /agent/approvals/{requestId}/approve` | 批准并提交服务端记录 |
| `POST /agent/approvals/{requestId}/reject` | 拒绝，可传 `reason` |
| `POST /agent/approvals/{requestId}/retry` | 失败重试，`UNKNOWN` 需传 `confirmResubmit=true` |
| `POST /agent/approvals/{requestId}/cancel` | 关闭待审批或失败/未知请求，可传 `reason` |
| `POST /agent/approvals/cancel-by-mailbox` | 按 `mailboxId` 取消未执行审批 |
| `GET /agent/approvals/{requestId}/attachments/{attachmentId}` | 下载审批附件 |

账号列表会包含 `provider=NATIVE` 的原生邮箱行。工作台的外部邮箱弹窗对这些行只展示状态并引导到「原生邮箱」页面，不提供同步、断开或重新连接，避免绕过完整地址确认和原生删除编排。

## 邮箱级 API Key

每把 Key 绑定一个邮箱内部 ID，读取权限和发信规则独立。同一邮箱可以签发多把 Key，撤销其中一把不影响其他 Key。外部邮箱与原生邮箱都使用 `mail_account.id`；当前工作台统一以 `mailboxType=ACCOUNT` 访问。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /mailboxes/{mailboxType}/{mailboxId}/agent-keys` | 列出该邮箱的 Key、状态、读取权限、发信规则和最近使用时间 |
| `POST /mailboxes/{mailboxType}/{mailboxId}/agent-keys` | 签发 Key，提交 `name`、`readAllowed`、`sendPolicy` 和可选的 `botId`；省略 `botId` 表示外部使用 |
| `DELETE /mailboxes/{mailboxType}/{mailboxId}/agent-keys/{keyId}` | 独立撤销一把 Key |
| `POST /mailboxes/{mailboxType}/{mailboxId}/agent-keys/revoke-all` | 撤销该邮箱全部 Key，供删除邮箱等运维流程使用 |

签发请求与响应示例：

```json
{
  "name": "review-agent",
  "readAllowed": true,
  "sendPolicy": "APPROVAL_REQUIRED"
}
```

```json
{
  "key": "smk_ab12_full_secret_value",
  "agentKey": {
    "keyId": 11,
    "keyPrefix": "smk_ab12",
    "name": "review-agent",
    "mailbox": { "type": "ACCOUNT", "id": 3, "address": "agent@smail.example", "provider": "NATIVE" },
    "permissions": {
      "read": true,
      "sendPolicy": "APPROVAL_REQUIRED",
      "canSendDirectly": false,
      "requiresApproval": true
    },
    "status": "ACTIVE",
    "createdAt": "2026-12-07T08:00:00",
    "lastUsedAt": null,
    "revokedAt": null,
    "revokedReason": null
  }
}
```

`sendPolicy` 取 `FORBIDDEN`（禁止发信）、`APPROVAL_REQUIRED`（逐封审批）或 `ALLOWED`（允许直接发信）。`key` 只在签发响应中出现一次，之后的列表只返回 `keyPrefix`；前端关闭提示、切换邮箱或退出后不再展示。撤销后 `status=REVOKED`，旧 Key 的请求必须被拒绝。

### 邮件头 Key 归因

`GET /mailbox/items/{itemId}/key-attribution` 返回当前用户可见的一封邮件的 Key 使用归因：

```json
{
  "itemId": 42,
  "accountId": 3,
  "entries": [
    {
      "operation": "READ_DETAIL",
      "maskedKey": "smk_ab12...",
      "occurredAt": "2026-12-09T10:00:00",
      "bot": { "botId": "builtin-assistant", "name": "SMail 助手" }
    }
  ]
}
```

`operation=READ_DETAIL` 只来自 `agent_access_audit` 中 `decision=ALLOW` 的详情读取记录，resource 必须精确等于 `mailbox:<type>:<accountId>/item:<itemId>`；拒绝事件已在通知中展示，不进入详情归因。`operation=SEND` 只在邮件位于 `SENT` 文件夹且 `agent_send_request` 的提交结果 `mailId` 完全相等时出现；服务端按当前用户和邮箱分页扫描已提交记录并逐条解析 JSON，不依赖数据库方言的 JSON 函数，也不会因同前缀 `mailId` 的排序把真实命中挤出首批。数据按当前用户和邮箱归属过滤，其他账号的条目返回 `404`。`bot` 只在 Key 签发时显式绑定合法内置 Bot、该 Key 仍属于当前用户和该邮箱、且事件时间不早于绑定时间时出现；历史无绑定、Key 已删除或非法、跨用户/跨邮箱、事件早于绑定均返回 `null`，不按唯一 Key 推断，也不会抛 500。前端把这类记录显示为「外部 Key · 绑定 <Bot 名>」，不表示邮件由内置 Bot 运行时执行。响应只含操作、掩码 Key、时间和可选 Bot，不返回原因、Key 名称或其他非必要字段；`maskedKey` 已由服务端截断，不会返回完整 Key。

## 发信审批

审批绑定一封具体邮件、发起请求的 Key 和邮箱。列表返回摘要并分页，展开详情时再读取正文、附件和结果。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /agent/approvals?mailboxId=3&status=PENDING&page=1&pageSize=20` | 按邮箱和状态筛选，返回 `PageResponse<AgentApprovalSummary>`；省略 `status` 表示全部 |
| `GET /agent/approvals/{requestId}` | 读取具体邮件正文、附件、拒绝原因和执行结果 |
| `POST /agent/approvals/{requestId}/approve` | 批准并触发提交，返回详情 |
| `POST /agent/approvals/{requestId}/reject` | 拒绝，可选 `{ "reason": "..." }`，返回详情 |
| `POST /agent/approvals/{requestId}/retry` | 对 `FAILED`/`UNKNOWN` 重试，需 `{ "confirmResubmit": true }` |
| `GET /agent/approvals/{requestId}/attachments/{attachmentId}` | 下载审批附件 |

列表摘要示例：

```json
{
  "requestId": "req-5",
  "mailboxId": 3,
  "mailboxEmail": "agent@smail.example",
  "keyId": "11",
  "subject": "季度复盘",
  "recipients": { "to": ["alice@example.com"], "cc": [], "bcc": [] },
  "status": "PENDING",
  "attachmentCount": 1,
  "attempts": 0,
  "createdAt": "2026-12-07T09:00:00",
  "updatedAt": "2026-12-07T09:00:00",
  "submittedAt": null
}
```

详情在此基础上增加 `mailboxKind`、`sendPolicy`、`contentText`、`contentHtml`、`attachments`、`result`、`errorMessage`、`rejectReason`、`cancelReason` 及各阶段时间。状态包括 `PENDING`、`APPROVED`、`SUBMITTING`、`SUBMITTED`、`FAILED`、`UNKNOWN`、`REJECTED`、`CANCELLED`。只有 `PENDING` 显示批准和拒绝操作；批准后的实际提交结果由 `status`、`result.status`、`result.mailId`、`errorMessage` 反馈。`SUBMITTING` 只是执行者已认领，不代表已经发送。

## 原生邮箱管理

原生邮箱由 SMail Server 分配地址并存储邮件，用户可以不绑定 Gmail 或 QQ 直接创建。Core 为每个原生邮箱在 `mail_account` 中建立 `provider=NATIVE` 的账号行。`id` 是原生邮箱内部 ID，删除只按它定位；`accountId` 是 Core 邮箱账号 ID，Key 与审批按它关联。当前后端分支创建时两者相同，但前端按两者可能不同处理，不互相替代。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /native-mailboxes` | 列出当前用户创建的原生邮箱、域名、状态和创建代数 |
| `POST /native-mailboxes` | 用 `localPart` 和可选 `displayName` 创建地址；地址占用返回冲突错误 |
| `DELETE /native-mailboxes/{id}` | 永久删除，请求体必须带用户重新输入的完整 `confirmAddress` |

创建响应示例：

```json
{
  "id": 12,
  "accountId": 34,
  "address": "review@smail.example",
  "localPart": "review",
  "displayName": "Review Agent",
  "domain": "smail.example",
  "status": "ACTIVE",
  "generation": 1,
  "createdAt": "2026-12-07T08:00:00Z",
  "deletedAt": null
}
```

删除请求与结果：

```http
DELETE /native-mailboxes/12
Content-Type: application/json
```

```json
{ "confirmAddress": "review@smail.example" }
```

```json
{
  "id": 12,
  "address": "review@smail.example",
  "status": "DELETED",
  "alreadyDeleted": false,
  "deletedAt": "2026-12-07T09:00:00Z",
  "revokedKeyCount": 2,
  "cancelledApprovalCount": 1,
  "purgedMailCount": 7
}
```

`confirmAddress` 与邮箱地址不一致时服务端拒绝且不改变邮箱。删除成功后前端展示状态、撤销的 Key 数、取消的待审批数和清除的邮件数；删除中断或刷新后行状态为 `DELETING` 时，前端继续显示“继续删除”，用同一内部 ID 重试。地址重新创建会得到新的 `id` 和 `accountId`，旧 Key 与旧审批继续失效。

## AI 设置与工作台

| 方法与路径 | 用途 |
| --- | --- |
| `PATCH /users/me/settings` | 更新 `aiEnabled`、`agentAutoWriteEnabled`、`preSendCheckEnabled`，或 BYOK 模型配置 `llmProvider`、`llmBaseUrl`、`llmModel`、`llmApiKey`、`clearApiKey` |
| `POST /users/me/settings/llm/test` | 验证模型配置，返回 `ok`、`latencyMs`、`message` 等信息 |
| `POST /ai/mails/{mailId}/summary`、`POST /ai/mails/{mailId}/reply-draft`、`POST /ai/mails/{mailId}/analyze` | 针对某封邮件执行指定 AI 任务 |
| `POST /analysis/mail-items/{itemId}/retry`、`POST /analysis/reanalyze-recent` | 重试单封分析或按 `limit` 重新排入近期邮件 |
| `POST /ai/compose`、`POST /ai/rewrite` | 按意图生成邮件或润色、翻译现有文本 |
| `POST /ai/pre-send-check`、`POST /ai/briefing` | 发送前检查与按需收件箱简报 |
| `GET /agent/health`、`POST /agent/chat`、`POST /agent/actions/execute` | Agent 状态、对话与执行允许的邮件操作 |

Spring Boot 与 Agent 的服务间协议见 [Agent Plugin API](./agent-plugin-api.md)。
