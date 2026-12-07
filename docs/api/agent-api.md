# Agent Key 与外部读取 API

本文是 A03 阶段对审批 Agent、外部 Agent 和工作台 Key 管理的接口契约。产品规则见 [CONTEXT.md](../../CONTEXT.md)，工作台现有接口见 [frontend-api.md](frontend-api.md)。

## 1. 邮箱身份与 Key

- `mailboxType` 在 V1 为 `ACCOUNT`，对应 `mail_account.id`；原生邮箱接入后使用 `NATIVE`，不改变 Key 的字段结构。
- 一把 Key 只绑定一个邮箱内部 ID，包含读取权限和三种发信权限之一：

| 发信权限 | 含义 |
| --- | --- |
| `FORBIDDEN` | 禁止发信 |
| `APPROVAL_REQUIRED` | 逐封审批 |
| `ALLOWED` | 允许直接发信 |

- 读取权限与发信权限独立。`read=false` 的 Key 仍可被审批校验，但读取接口返回 403。
- 同一邮箱可以签发多把 Key；撤销其中一把不影响其他 Key。
- 原始 Key 形如 `smk_<随机值>`，只在签发响应中出现一次。服务端只保存 SHA-256 哈希，列表只返回 `keyPrefix`。

## 2. 工作台 Key 管理

以下接口使用工作台会话 `Authorization: Bearer <user token>`。路径中的 `mailboxType`/`mailboxId` 必须属于当前用户，否则返回 404。

| 方法与路径 | 用途 |
| --- | --- |
| `POST /api/v1/mailboxes/{mailboxType}/{mailboxId}/agent-keys` | 签发 Key |
| `GET /api/v1/mailboxes/{mailboxType}/{mailboxId}/agent-keys` | 列出该邮箱的 Key（含已撤销） |
| `DELETE /api/v1/mailboxes/{mailboxType}/{mailboxId}/agent-keys/{keyId}` | 独立撤销一把 Key |
| `POST /api/v1/mailboxes/{mailboxType}/{mailboxId}/agent-keys/revoke-all` | 撤销该邮箱全部 Key（用户自助） |

签发请求：

```http
POST /api/v1/mailboxes/ACCOUNT/12/agent-keys
Authorization: Bearer <user token>
Content-Type: application/json

{
  "name": "审批 Agent",
  "readAllowed": true,
  "sendPolicy": "APPROVAL_REQUIRED"
}
```

签发响应（`key` 只出现一次）：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "key": "smk_xxx",
    "agentKey": {
      "keyId": 3,
      "keyPrefix": "smk_xxxxxxxxxxxx",
      "name": "审批 Agent",
      "mailbox": {
        "type": "ACCOUNT",
        "id": 12,
        "address": "agent@example.com",
        "provider": "PROJECT"
      },
      "permissions": {
        "read": true,
        "sendPolicy": "APPROVAL_REQUIRED",
        "canSendDirectly": false,
        "requiresApproval": true
      },
      "status": "ACTIVE",
      "createdAt": "2026-12-07T20:00:00",
      "lastUsedAt": null,
      "revokedAt": null,
      "revokedReason": null
    }
  }
}
```

撤销单把 Key 返回 `{"code":0,"message":"success","data":null}`。`revoke-all` 返回 `{"revoked": 2}`。

### 工作台前端样例

```ts
type SendPolicy = 'FORBIDDEN' | 'APPROVAL_REQUIRED' | 'ALLOWED'

export interface AgentKey {
  keyId: number
  keyPrefix: string
  name: string
  mailbox: { type: string; id: number; address: string; provider: string }
  permissions: {
    read: boolean
    sendPolicy: SendPolicy
    canSendDirectly: boolean
    requiresApproval: boolean
  }
  status: 'ACTIVE' | 'REVOKED'
  createdAt: string
  lastUsedAt?: string | null
  revokedAt?: string | null
  revokedReason?: string | null
}

export async function issueAgentKey(
  mailboxId: number,
  payload: { name: string; readAllowed: boolean; sendPolicy: SendPolicy }
): Promise<{ key: string; agentKey: AgentKey }> {
  const response = await fetch(`/api/v1/mailboxes/ACCOUNT/${mailboxId}/agent-keys`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${localStorage.getItem('smartmail_token')}`
    },
    body: JSON.stringify(payload)
  })
  const body = await response.json()
  if (!response.ok || body.code !== 0) throw new Error(body.message || '签发 Key 失败')
  return body.data
}
```

## 3. 外部 Agent 读取 API

鉴权使用 `X-SMail-Key: smk_...` 或 `Authorization: Bearer smk_...`。Key 必须处于 `ACTIVE`，且路径中的邮箱必须等于 Key 绑定的邮箱，否则返回 403 并记录拒绝审计。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /api/v1/agent/key` | 读取当前 Key 的身份和权限（不含原始 Key） |
| `GET /api/v1/agent/mailboxes/{type}/{id}/messages` | 按 `folder`、`page`、`pageSize` 列出邮件 |
| `GET /api/v1/agent/mailboxes/{type}/{id}/search` | 按 `keyword`、`sender`、`read`、`starred`、`folder`、`categoryId`、`dateFrom`、`dateTo`、分页搜索 |
| `GET /api/v1/agent/mailboxes/{type}/{id}/messages/{itemId}` | 读取邮件详情 |
| `GET /api/v1/agent/mailboxes/{type}/{id}/attachments/{attachmentId}` | 下载该邮箱内邮件的附件 |

示例：

```bash
curl -H "X-SMail-Key: smk_xxx" \
  "http://127.0.0.1:8080/api/v1/agent/mailboxes/ACCOUNT/12/messages?folder=INBOX&page=1&pageSize=20"

curl -H "Authorization: Bearer smk_xxx" \
  "http://127.0.0.1:8080/api/v1/agent/mailboxes/ACCOUNT/12/search?keyword=invoice"

curl -H "X-SMail-Key: smk_xxx" \
  "http://127.0.0.1:8080/api/v1/agent/mailboxes/ACCOUNT/12/messages/88"
```

读取语义：

- 列表、搜索、详情和附件都通过同一邮箱范围校验；条目、邮件和附件必须属于该邮箱和该用户。
- 读取不会隐式修改 `read_flag`、`star_flag` 或 `deleted_flag`。工作台的 `PATCH /api/v1/mailbox/items/{itemId}/read` 等显式操作保持不变。
- 跨用户资源返回 404，路径邮箱与 Key 邮箱不一致返回 403，缺少或无效 Key 返回 401。
- 未授予读取权限的 Key 调用读取接口返回 403。

## 4. 审批 Agent Key 校验接口

供 A04 发信审批服务调用。调用方使用部署配置的 `smartmail.internal-token`，请求体中的原始 Key 只用于校验，不写入审计。

```http
POST /internal/v1/agent-keys/verify
X-Internal-Token: <internal token>
Content-Type: application/json

{ "key": "smk_xxx" }
```

响应（撤销后仍返回最后已知邮箱身份，便于审计和展示）：

```json
{
  "code": 0,
  "data": {
    "valid": false,
    "reason": "KEY_REVOKED",
    "key": {
      "keyId": 3,
      "keyPrefix": "smk_xxxxxxxxxxxx",
      "name": "审批 Agent",
      "mailbox": { "type": "ACCOUNT", "id": 12, "address": "agent@example.com", "provider": "PROJECT" },
      "permissions": {
        "read": true,
        "sendPolicy": "APPROVAL_REQUIRED",
        "canSendDirectly": false,
        "requiresApproval": false
      },
      "status": "REVOKED",
      "createdAt": "2026-12-07T20:00:00",
      "lastUsedAt": "2026-12-07T20:05:00",
      "revokedAt": "2026-12-07T20:10:00",
      "revokedReason": "owner revoked"
    }
  }
}
```

A04 可以据此判断：`valid` 决定是否继续；`mailbox` 决定发信身份；`permissions.read` 决定读能力；`sendPolicy` 决定禁止发信、逐封审批或允许直发；`REVOKED` 必须拒绝执行。A04 接入前可用 `com.smartmail.agentkey.support.StubAgentKeyVerifier` 作为测试替身，按相同字段构造 ACTIVE/REVOKED 场景。

## 5. 集成负责人按邮箱撤销全部 Key

```http
POST /internal/v1/mailboxes/ACCOUNT/12/agent-keys/revoke-all
X-Internal-Token: <internal token>
Content-Type: application/json

{ "reason": "native mailbox deleted" }
```

返回 `{"revoked": 2}`。该入口按邮箱内部 ID 工作，不要求知道所有者会话，供 A05 永久删除邮箱或运维封禁使用。撤销是幂等的：已撤销的 Key 不会重复计数。

## 6. 审计

`agent_access_audit` 记录调用主体、动作、目标邮箱、资源、允许/拒绝、原因、IP 和 User-Agent。

- 动作包括 `AUTHENTICATE`、`KEY_SELF`、`READ_LIST`、`READ_SEARCH`、`READ_DETAIL`、`READ_ATTACHMENT`、`KEY_VERIFY`、`KEY_REVOKE_ALL`。
- `decision` 为 `ALLOW`/`DENY`；拒绝原因使用稳定代码：`MISSING_KEY`、`INVALID_KEY_FORMAT`、`KEY_NOT_FOUND`、`KEY_REVOKED`、`MAILBOX_NOT_FOUND`、`MAILBOX_OWNER_MISMATCH`、`MAILBOX_MISMATCH`、`READ_FORBIDDEN`、`RESOURCE_NOT_FOUND`、`ACCESS_DENIED`、`UNEXPECTED_ERROR`。
- 审计只保存 Key 前缀和名称，不保存原始 Key 或哈希。
- 审计写入失败不会让已成功的读取失败；服务端记录告警日志。
