# SmartMail MVP API 草案

本文记录目标 MVP 的接口契约。主原则是：前端主体验调用 Workspace View API，不直接拼数据库表。

## 1. 通用约定

### 1.1 响应格式

```json
{
  "code": 0,
  "message": "success",
  "data": {}
}
```

### 1.2 分页格式

```json
{
  "records": [],
  "total": 100,
  "page": 1,
  "pageSize": 20
}
```

### 1.3 认证

登录后前端通过请求头携带：

```text
Authorization: Bearer <token>
```

## 2. Auth API

### POST `/api/v1/auth/register`

```json
{
  "email": "demo@smartmail.local",
  "username": "Demo",
  "password": "123456"
}
```

### POST `/api/v1/auth/login`

```json
{
  "email": "demo@smartmail.local",
  "password": "123456"
}
```

响应：

```json
{
  "token": "jwt-token",
  "userId": 1,
  "email": "demo@smartmail.local",
  "username": "Demo"
}
```

### POST `/api/v1/auth/logout`

注销当前 Bearer Token（加入服务端内存黑名单，立即失效）。

### POST `/api/v1/auth/refresh`

携带有效 Bearer Token 换取新 Token。

### GET `/api/v1/users/me`

返回当前用户信息和 `settings`（`aiEnabled`、`agentAutoWriteEnabled`）。

### PATCH `/api/v1/users/me`

修改当前用户昵称（`{"username": "..."}`）。

### POST `/api/v1/users/me/password`

修改登录密码（`{"oldPassword": "...", "newPassword": "..."}`）。

### PATCH `/api/v1/users/me/settings`

更新用户 AI 插件开关与 Agent 自动写策略：

```json
{
  "aiEnabled": true,
  "agentAutoWriteEnabled": false
}
```

## 3. Workspace API

### GET `/api/v1/workspace/views`

返回左侧工作区导航需要的数据。

```json
{
  "views": [
    { "key": "today", "label": "Today", "count": 3 },
    { "key": "important", "label": "Important", "count": 2 },
    { "key": "unread", "label": "Unread", "count": 8 },
    { "key": "junk", "label": "Junk", "count": 1 }
  ],
  "folders": [
    { "key": "inbox", "label": "Inbox", "count": 12 },
    { "key": "sent", "label": "Sent", "count": 5 },
    { "key": "drafts", "label": "Drafts", "count": 1 },
    { "key": "trash", "label": "Trash", "count": 0 }
  ],
  "categories": [
    { "id": 1, "name": "课程", "color": "#4f46e5" },
    { "id": 2, "name": "Other", "color": "#64748b" },
    { "id": 3, "name": "Junk Mail", "color": "#ef4444" }
  ]
}
```

### GET `/api/v1/workspace/mail-items`

查询中栏邮件列表。

参数：

| 参数 | 说明 |
| --- | --- |
| `view` | `inbox`、`sent`、`drafts`、`trash`、`junk`、`today`、`important`、`unread` |
| `categoryId` | 可选，按用户类别过滤 |
| `keyword` | 可选，关键词 |
| `syncSince` | 可选，拉取某个时间点之后更新的邮件条目 |
| `page` | 页码 |
| `pageSize` | 每页数量 |

响应记录：

```json
{
  "itemId": 101,
  "mailId": 88,
  "folder": "INBOX",
  "senderEmail": "teacher@smartmail.local",
  "subject": "项目阶段汇报提醒",
  "summaryPreview": "请在明天下午前提交项目进度并准备演示。",
  "category": { "id": 1, "name": "课程", "color": "#4f46e5" },
  "analysisStatus": "SUCCEEDED",
  "riskLevel": "LOW",
  "read": false,
  "starred": false,
  "priority": "HIGH",
  "priorityScore": 86,
  "hasAttachment": true,
  "receivedAt": "2026-06-10T10:30:00"
}
```

### GET `/api/v1/workspace/mail-items/{itemId}`

返回右侧 Mail Detail Drawer 数据。

```json
{
  "itemId": 101,
  "mailId": 88,
  "folder": "INBOX",
  "senderEmail": "teacher@smartmail.local",
  "recipients": ["demo@smartmail.local"],
  "subject": "项目阶段汇报提醒",
  "contentText": "请各组在明天下午前提交项目进度...",
  "contentHtml": null,
  "read": false,
  "starred": false,
  "priority": "HIGH",
  "analysis": {
    "status": "SUCCEEDED",
    "summary": ["明天下午前提交项目进度", "准备 5 分钟阶段演示"],
    "category": { "id": 1, "name": "课程", "color": "#4f46e5" },
    "junk": false,
    "priority": "HIGH",
    "priorityScore": 86,
    "riskLevel": "LOW",
    "riskHints": []
  },
  "attachments": [
    {
      "id": 5001,
      "fileName": "requirements.pdf",
      "mimeType": "application/pdf",
      "fileSize": 204800,
      "downloadUrl": "/api/v1/attachments/5001/download"
    }
  ],
  "agent": {
    "currentMailAgentAvailable": true
  }
}
```

## 4. Compose 与附件 API

### POST `/api/v1/compose/attachments`

选择文件后立即上传为 Pending Attachment。

请求：`multipart/form-data`

响应：

```json
{
  "pendingAttachmentId": 123,
  "fileName": "report.docx",
  "mimeType": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  "fileSize": 102400,
  "status": "UPLOADED"
}
```

### DELETE `/api/v1/compose/attachments/{pendingAttachmentId}`

移除未绑定附件。

### POST `/api/v1/mails/send`

发送邮件并绑定 Pending Attachment。

```json
{
  "to": ["alice@smartmail.local"],
  "cc": [],
  "bcc": [],
  "subject": "SmartMail MVP 联调",
  "contentText": "这是一封测试邮件。",
  "contentHtml": null,
  "pendingAttachmentIds": [123]
}
```

响应：

```json
{
  "mailId": 88,
  "messageNo": "SM-20260610-0001",
  "delivery": {
    "delivered": ["alice@smartmail.local"],
    "failed": []
  }
}
```

## 5. Mailbox 操作 API

### PATCH `/api/v1/mailbox/items/{itemId}/read`

```json
{
  "read": true
}
```

### PATCH `/api/v1/mailbox/items/{itemId}/star`

```json
{
  "starred": true
}
```

### PATCH `/api/v1/mailbox/items/{itemId}/category`

```json
{
  "categoryId": 1
}
```

### POST `/api/v1/mailbox/items/{itemId}/move`

支持 `JUNK`、`INBOX`、`TRASH` 和 `RESTORE`。移入 `TRASH` 会记录原文件夹，重复调用不会永久删除邮件。对垃圾箱中的邮件使用 `RESTORE` 可返回原文件夹。

```json
{
  "folder": "JUNK"
}
```

### DELETE `/api/v1/mailbox/items/{itemId}/categories/{categoryId}`

从指定邮件移除某个标签。

### POST `/api/v1/mailbox/items/batch/{read|star|delete|move}`

批量更新选中邮件条目（`itemIds: number[]`）。

### GET `/api/v1/mailbox/search`

支持 `keyword`、`folder`、`categoryId`、`starred`、`sender`、`read`、`dateFrom`（`YYYY-MM-DD`）、`dateTo`、`page`、`pageSize` 组合搜索。

## 6. Category API

### GET `/api/v1/categories`

返回当前用户类别。

### POST `/api/v1/categories`

```json
{
  "name": "课程",
  "color": "#4f46e5"
}
```

### PATCH `/api/v1/categories/{categoryId}`

更新名称或颜色。

### DELETE `/api/v1/categories/{categoryId}`

删除用户类别。被删除类别下的邮件回到 Other。

## 7. Mail Sync 与行为事件 API

### GET `/api/v1/workspace/sync`

轻量同步接口，用于登录后拉取、手动刷新或轮询更新。

参数：

| 参数 | 说明 |
| --- | --- |
| `since` | 可选，上次同步时间 |

响应：

```json
{
  "serverTime": "2026-06-10T10:35:00",
  "unreadCount": 8,
  "changedItems": [],
  "deletedItemIds": []
}
```

### POST `/api/v1/mailbox/items/{itemId}/events`

记录用户行为信号，用于优先级预测。

```json
{
  "eventType": "OPENED"
}
```

`eventType` 可选：

- `OPENED`
- `REPLIED`
- `STARRED`
- `DELETED`
- `MARKED_JUNK`

## 8. 交互式 Agent API（已落地后端门面）

### GET `/api/v1/agent/health`

返回全局及当前用户的 AI 开关状态、Agent 可达性与当前推理引擎（`RULES` / `DEEPSEEK`）。

### POST `/api/v1/agent/chat`

向 Current-Mail Agent 或 Global Agent 发送消息：

```json
{
  "sessionId": "as_123",
  "scope": "CURRENT_MAIL",
  "mailItemId": 101,
  "message": "把这封邮件设为高优先级"
}
```

`agentAutoWriteEnabled=false` 时返回 `pendingActions` 供前端确认；为 `true` 时后端直接执行白名单动作并返回 `EXECUTED`。

### POST `/api/v1/agent/actions/execute`

用户确认后提交写操作，由后端校验权限并通过内部工具服务落地执行。

## 9. AI Analysis API

前端一般不直接触发自动分析，但需要能查看状态或手动重试。

### POST `/api/v1/analysis/mail-items/{itemId}/retry`

重新排队分析当前邮件。

响应：

```json
{
  "analysisStatus": "PENDING"
}
```

## 10. Settings API

### GET `/api/v1/settings`

返回用户设置。

```json
{
  "aiEnabled": true,
  "llmProvider": "DEEPSEEK",
  "hasLlmApiKey": false,
  "agentAutoWriteEnabled": false,
  "mailPollingIntervalSeconds": 30
}
```

### PATCH `/api/v1/settings`

```json
{
  "aiEnabled": true,
  "llmProvider": "DEEPSEEK",
  "llmApiKey": "sk-***",
  "agentAutoWriteEnabled": false
}
```

后端不应把 API Key 明文返回前端。

## 11. Internal Tool API

仅 Agent 调用，需要内部 token：

```text
X-Internal-Token: smartmail-internal-dev-token
```

### GET `/internal/v1/tools/mail-items/{itemId}/context`

读取当前邮件上下文。

### GET `/internal/v1/tools/mail-search`

RAG Tool 或 mock RAG Tool 使用。MVP 可返回演示数据。

参数：

| 参数 | 说明 |
| --- | --- |
| `userId` | 用户 ID |
| `query` | 检索问题 |
| `limit` | 数量 |

### POST `/internal/v1/tools/analysis-results`

自动分析管道写回摘要、分类、Junk、优先级、风险提示和状态。

### POST `/internal/v1/tools/mail-actions`

交互式 Agent 的写操作执行入口。只有用户确认后，后端才应调用实际写操作。

## 12. 状态枚举

### `analysisStatus`

- `PENDING`
- `SUCCEEDED`
- `FAILED`
- `DISABLED`

### `folder`

- `INBOX`
- `SENT`
- `DRAFTS`
- `TRASH`
- `JUNK`

### `priority`

- `LOW`
- `NORMAL`
- `HIGH`
- `URGENT`

### `riskLevel`

- `NONE`
- `LOW`
- `MEDIUM`
- `HIGH`

### `agent scope`

- `CURRENT_MAIL`
- `GLOBAL`
