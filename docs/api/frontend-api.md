# SMail 前端 API

本文记录当前 Spring Boot 提供的接口。路径以 `/api/v1` 为统一前缀。前端的请求适配和类型定义见 [client.ts](../../frontend/src/api/client.ts) 与 [mail.ts](../../frontend/src/types/mail.ts)，后端运行时可在 `/swagger-ui.html` 查阅完整接口。目标能力见 [CONTEXT.md](../../CONTEXT.md)。原生邮箱自助管理、外部 Agent Key 和按 Key 发信审批目前属于产品计划。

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
| `GET /mailbox` | 基础文件夹列表，使用 `folder`、`page`、`pageSize` |
| `GET /mailbox/search` | 按 `keyword`、`sender`、`folder`、`categoryId`、`read`、`starred`、`dateFrom`、`dateTo`、`accountId` 查询，返回分页结果 |
| `GET /workspace/views` | Workspace 导航的视图、文件夹和分类计数 |
| `GET /workspace/mail-items` | 按 `view`、`categoryId`、`keyword`、`accountId`、`page`、`pageSize` 读取工作台列表 |
| `GET /workspace/mail-items/{itemId}` | 返回带分析摘要的邮件详情 |
| `GET /notifications/poll` | 可传上次返回的 `cursor` 为 `since`，查询新邮件统计及未读计数 |

基础文件夹包括 `INBOX`、`SENT`、`DRAFTS`、`TRASH`、`JUNK`。星标可用搜索或 Workspace 视图读取。前端草稿存在浏览器中。

## 邮件和附件

邮件原文使用 `mailId`，用户邮箱中的条目使用 `itemId`。站内发信按已注册用户地址投递，通过已连接账号发信时由对应服务商提交。

| 方法与路径 | 请求与用途 |
| --- | --- |
| `POST /mails`、`POST /mails/send` | `to`、`subject`、`contentText` 必填，可提交 `cc`、`bcc`、`contentHtml`、`pendingAttachmentIds`、`parentMailId`、`accountId` |
| `GET /mails/{mailId}`、`GET /mails/items/{itemId}` | 读取基础邮件详情 |
| `GET /mails/{mailId}/thread`、`GET /mails/{mailId}/path` | 读取可见会话或回复路径 |
| `POST /compose/attachments` | 上传 `multipart/form-data` 的 `file`，返回待绑定附件 ID |
| `DELETE /compose/attachments/{pendingAttachmentId}` | 移除待绑定附件 |
| `GET /attachments/{id}/download` | 下载当前用户有权访问的附件 |
| `PATCH /mailbox/items/{itemId}/read`、`PATCH /mailbox/items/{itemId}/star` | 提交 `read` 或 `starred` 更新单封状态 |
| `POST /mailbox/items/{itemId}/move`、`DELETE /mailbox/items/{itemId}` | 提交 `folder` 移动条目，或删除条目 |
| `PATCH /mailbox/items/{itemId}/category`、`DELETE /mailbox/items/{itemId}/categories/{categoryId}` | 分配或移除分类 |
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

这里的邮箱账号指已连接的 Provider 账号。`PROJECT` 需要先在外部邮件设施开通，移除连接会保留本地导入的邮件条目。`QQ` 继续接受邮箱授权码并自动使用 QQ 预设服务器；`IMAP_SMTP` 用于任意服务器配置，连接前可以单独测试收信和发信。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /mail-accounts` | 列出当前用户的邮箱账号、连接状态、上次同步及同步错误 |
| `POST /mail-accounts` | 连接邮箱。`QQ`/`PROJECT` 保持原有 `provider`、`email`、`secret`；任意 IMAP/SMTP 使用 `provider=IMAP_SMTP` 并提交下面的服务器字段 |
| `POST /mail-accounts/imap/test` | 使用与连接相同的字段测试 IMAP 登录、SMTP 登录和文件夹发现，不创建账号 |
| `POST /mail-accounts/gmail/authorize` | 创建浏览器会话绑定的 OAuth 流程，返回跳转 URL |
| `GET /mail-accounts/gmail/callback` | Google 回调，处理授权后进入邮箱工作台 |
| `POST /mail-accounts/{id}/sync` | 手动同步有权访问的连接账号，返回 `imported` 等同步结果 |
| `DELETE /mail-accounts/{id}` | 断开连接并清除本地凭据。Gmail 连接还会尝试远端撤销授权 |

IMAP/SMTP 连接与测试共用以下可选字段，`preset=QQ` 时服务端使用 QQ 预设，`preset=CUSTOM` 时以前端提交的主机和端口为准：

```json
{
  "provider": "IMAP_SMTP",
  "email": "agent@example.com",
  "secret": "auth-code",
  "preset": "CUSTOM",
  "displayName": "Agent",
  "imapHost": "imap.example.com",
  "imapPort": 993,
  "imapSecurity": "SSL",
  "smtpHost": "smtp.example.com",
  "smtpPort": 465,
  "smtpSecurity": "SSL"
}
```

`POST /mail-accounts/imap/test` 返回 `ok`、`imapOk`、`imapMessage`、`smtpOk`、`smtpMessage`、解析后的主机端口和 `discoveredFolders`。连接失败时前端保留表单并展示服务端原因；连接成功后触发账号刷新和当前列表刷新。同步结果在账号行内展示导入数量或错误，账号对象可附带 `displayName`、`isNative`、`nativeMailboxId`。

邮件列表和详情提供 `accountId`、`accountEmail`。工作台列表与邮箱搜索支持传入 `accountId`。发送接口可传 `accountId` 选择身份，外部回复在未指定身份时使用原邮件账号。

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
