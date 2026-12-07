# Agent 发信与审批 API（A04）

产品规则见 [CONTEXT.md](../../CONTEXT.md)，工作包见[开发计划](../../开发计划.md)。本文记录 A04.1–A04.2 的 Key 校验、三种发信模式、审批与结果接口，并给出与 A03（Key 管理）和 A05（原生邮箱删除）对接的契约与样例。

## 1. 认证与 Key 契约

外部 Agent 通过请求头访问 Core：

```http
X-SMail-Key: smk_<secret>
```

Key 由 A03.2 的 Key 管理签发并绑定一个邮箱，发信规则为以下三种之一：

| 发信规则 | 行为 |
| --- | --- |
| `FORBIDDEN` | 拒绝发信，返回 403。 |
| `APPROVAL_REQUIRED` | 持久化待审批请求，返回 202；用户批准后才提交。 |
| `DIRECT` | 校验通过后立即以绑定邮箱身份提交。 |

A04 只依赖以下 Java 契约，A03.2 合入真实 Key 存储时实现它并关闭替身：

```java
public interface AgentKeyAuthorizer {
    Optional<AgentKeyPrincipal> authenticate(String rawKey);
    Optional<AgentKeyPrincipal> revalidate(String keyId);
}

public record AgentKeyPrincipal(
        String keyId, long userId, MailboxKind mailboxKind,
        long mailboxId, String mailboxEmail, SendPolicy sendPolicy) {}
```

约定：

- `authenticate` 每次请求校验原始 Key，不得把原始 Key 写入日志；真实实现应保存不可逆摘要。
- `revalidate` 在批准、重试等实际执行前重新读取 Key、绑定邮箱和当前发信规则，不能信任待审批记录中的快照。
- 返回空表示 Key 已撤销、邮箱已删除或绑定失效；`sendPolicy=FORBIDDEN` 同样禁止执行。
- `mailboxKind=CONNECTED` 的 `mailboxId` 对应当前 `mail_account.id`。A05 的原生邮箱使用 `NATIVE`，由发送网关路由。
- 审批记录会保存 `keyId`、邮箱、收件人、正文、附件摘要和服务端请求摘要，不保存原始 Key。

### Key 自检

```http
GET /api/v1/agent/key/validate
X-SMail-Key: smk_...
```

成功返回 Key 绑定身份和发信权限；缺失、未知或撤销的 Key 返回 `401`。样例见 [agent-key-direct.json](samples/agent-key-direct.json)。

### 开发替身

默认关闭。开发或测试通过配置打开，原始 Key 只存在于内存：

```yaml
smartmail:
  agent-keys:
    stub:
      enabled: true
      keys:
        - raw-key: smk_direct
          key-id: key_direct_01
          user-id: 1
          mailbox-kind: CONNECTED
          mailbox-id: 21
          mailbox-email: agent@example.net
          send-policy: DIRECT
```

`StubAgentKeyAuthorizer#revoke(keyId)` 可模拟撤销，用于验证“批准时重查授权”。生产环境必须实现 `AgentKeyAuthorizer` 并保持替身关闭。

## 2. Agent 发信

```http
POST /api/v1/agent/mail/send
X-SMail-Key: smk_...
Content-Type: application/json
```

```json
{
  "to": ["alice@example.com"],
  "cc": [],
  "bcc": [],
  "subject": "周报确认",
  "contentText": "请查收本周周报。",
  "contentHtml": null,
  "attachments": [
    {
      "name": "report.txt",
      "mimeType": "text/plain",
      "contentBase64": "5ZGo5oql"
    }
  ],
  "clientRequestId": "agent-run-20261207-001"
}
```

- `to` 必填，`cc`、`bcc` 可选；地址在服务端校验。
- 附件最多 10 个，单个大小受 `smartmail.attachment.max-file-size-bytes` 限制；内容保存到附件目录并计算 SHA-256。
- `clientRequestId` 可选，用于 Agent 重试去重。同一 Key 的相同 `clientRequestId` 返回原请求；请求内容不同时返回 409。
- 发信身份固定为 Key 绑定邮箱，请求不能指定 `from`。
- 发信入口对 JSON 请求体有 `smartmail.agent-approval.max-request-bytes`（默认 32MB）限制，附件总量再受 `max-attachment-total-bytes` 限制。

`DIRECT` 成功返回立即提交结果；`APPROVAL_REQUIRED` 返回 `202` 和 `requestId`。待审批请求只有在用户批准并实际提交后才变为 `SUBMITTED`。样例见 [agent-send-direct.json](samples/agent-send-direct.json) 与 [agent-send-pending.json](samples/agent-send-pending.json)。

### Agent 查询与直发重试

```http
GET /api/v1/agent/mail/requests/{requestId}
X-SMail-Key: smk_...

POST /api/v1/agent/mail/requests/{requestId}/retry
X-SMail-Key: smk_...
Content-Type: application/json

{"confirmResubmit": true}
```

查询只能读取同一把 Key 发起且属于同一账户的请求，其他 Key 返回 404。直发请求为 `FAILED`/`UNKNOWN` 时可重试；`UNKNOWN` 必须显式确认。`SUBMITTING` 超过 `smartmail.agent-approval.submitting-timeout-seconds` 会先转为 `UNKNOWN`。审批请求请使用工作台批准/重试接口。

## 3. 待审批状态

| 状态 | 含义 |
| --- | --- |
| `PENDING` | 等待用户批准或拒绝。 |
| `APPROVED` | 用户已批准，尚未开始提交。 |
| `SUBMITTING` | 已被单次执行者认领，正在提交；不视为已发送。 |
| `SUBMITTED` | 上游 Provider 已接受提交，记录消息号与收件人。 |
| `FAILED` | 提交前失败，可修复后重试。 |
| `UNKNOWN` | 已发起提交但结果未知；重试需显式确认，避免重复投递。 |
| `REJECTED` | 用户拒绝。 |
| `CANCELLED` | Key 撤销、邮箱删除或用户取消，未执行。 |

状态更新使用条件更新（例如仅 `PENDING` 可批准、仅 `APPROVED` 可认领、仅 `SUBMITTING` 可写结果），重复批准不会重复提交。

## 4. 工作台审批接口

以下接口使用工作台用户会话 `Authorization: Bearer <token>`。所有读写按当前用户过滤；其他用户访问返回 404。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /api/v1/agent/approvals` | 审批列表，可传 `mailboxId`、`status`、`page`、`pageSize` |
| `GET /api/v1/agent/approvals/{requestId}` | 审批详情，含收件人、正文、附件元数据与结果 |
| `POST /api/v1/agent/approvals/{requestId}/approve` | 批准并按服务端记录执行 |
| `POST /api/v1/agent/approvals/{requestId}/reject` | 拒绝，body 可传 `reason` |
| `POST /api/v1/agent/approvals/{requestId}/retry` | 失败重试，body 可传 `confirmResubmit` |
| `POST /api/v1/agent/approvals/{requestId}/cancel` | 用户关闭逐封审批请求（`PENDING`/`APPROVED`/`FAILED`/`UNKNOWN`），body 可传 `reason`；直发请求请用 Agent 状态/重试接口 |
| `POST /api/v1/agent/approvals/cancel-by-mailbox` | 按邮箱取消 `PENDING` / `APPROVED` 审批，body 传 `mailboxId`、`reason` |
| `GET /api/v1/agent/approvals/{requestId}/attachments/{attachmentId}` | 下载审批附件，仅请求所属用户可访问 |

列表只返回 `send_policy=APPROVAL_REQUIRED` 的请求，样例见 [approval-list.json](samples/approval-list.json)。详情直接展示创建时固定的收件人、正文和附件，见 [approval-detail.json](samples/approval-detail.json)。

### 批准

批准接口不接受客户端重新提交的收件人或正文，只使用 `agent_send_request` 里的服务端记录。处理顺序：

1. 仅 `PENDING` 能条件更新为 `APPROVED`；重复批准或并发批准不会重复进入执行。
2. 调用 `AgentKeyAuthorizer.revalidate(keyId)`，重新读取 Key、绑定邮箱和当前发信规则。
3. 仅 `APPROVED` 能条件更新为 `SUBMITTING`；只有一个执行者能认领。
4. 再查一次授权，然后按附件快照调用 Provider。
5. 实际提交返回后才写 `SUBMITTED`；失败写 `FAILED`，可能已提交但结果不明写 `UNKNOWN`。

成功结果见 [approval-approve-result.json](samples/approval-approve-result.json)。如果 Key 已撤销、被改成 `FORBIDDEN`、绑定邮箱变化或邮箱被删除，请求会转为 `CANCELLED` 并返回 409，不会调用 Provider。

### 拒绝

只接受 `PENDING`。成功后状态为 `REJECTED`，未绑定附件文件会清理，审计仍保留附件元数据。已批准、`SUBMITTING` 或已提交的请求不能拒绝。样例见 [approval-reject.json](samples/approval-reject.json)。

### 失败与重试

- `FAILED` 表示确认未提交，可直接重试：`{"confirmResubmit": false}`。Provider 通过 `MailSendException.Outcome.NOT_SUBMITTED` 明确区分连接/认证失败。
- `UNKNOWN` 表示可能已提交，必须显式传 `{"confirmResubmit": true}` 才允许再次提交，避免重复投递。Provider 在提交阶段失败或本地落库失败时返回 `UNKNOWN`。
- `FAILED`/`UNKNOWN` 审批可以通过 `/{requestId}/cancel` 关闭并清理未绑定附件，避免无法收敛的失败请求；取消后 `result.status` 与顶层 `status` 一致。
- 直发请求在真正调用 Provider 前会再次读取 Key。若 Key 规则已从 `DIRECT` 收紧为 `APPROVAL_REQUIRED`，本次直发会以 `FAILED` 结束（未提交），Agent 需按当前规则重新发起。
- `SUBMITTED` 的重试请求只返回当前结果，不会再次提交。
- 进程在 `SUBMITTING` 中退出时，超过 `smartmail.agent-approval.submitting-timeout-seconds`（默认 600 秒）后再次批准/重试会把该请求转为 `UNKNOWN`，要求用户检查发件箱后显式确认，不会自动重发。
- 每次重试都会重新校验 Key 与绑定邮箱；失败样例见 [approval-failed-result.json](samples/approval-failed-result.json)。

### 按邮箱取消

邮件工作台和 A05 删除原生邮箱时调用：

```http
POST /api/v1/agent/approvals/cancel-by-mailbox
Authorization: Bearer <token>
Content-Type: application/json

{"mailboxId": 22, "reason": "删除邮箱"}
```

仅取消 `PENDING` 和 `APPROVED`，不取消 `SUBMITTING` 或已提交请求，返回实际取消数量，见 [cancel-by-mailbox.json](samples/cancel-by-mailbox.json)。A03 撤销 Key 或 A05 在 Core 内部调用时使用：

```http
POST /internal/v1/agent/send-requests/cancel-by-mailbox
X-Internal-Token: <internal-token>
{"userId": 1, "mailboxId": 22, "reason": "删除邮箱"}

POST /internal/v1/agent/send-requests/cancel-by-key
X-Internal-Token: <internal-token>
{"keyId": "key_approval_01", "reason": "Key 已撤销"}
```

内部接口与现有 `/internal/v1/tools` 一样只应在受控网络访问。即使 A03/A05 没有及时调用取消接口，批准时的 `revalidate` 仍会拒绝已撤销 Key 或已删除邮箱。

## 5. 状态与并发约束

| 迁移 | 条件 |
| --- | --- |
| `PENDING -> APPROVED` | `markApprovedIfPending`，仅待审批 |
| `APPROVED/FAILED/UNKNOWN -> SUBMITTING` | `claimForSubmission`，单次认领并累加 attempts |
| `SUBMITTING -> SUBMITTED/FAILED/UNKNOWN` | `completeSubmission`，只有认领者能写结果 |
| `SUBMITTING -> UNKNOWN` | 超过超时时间且进程未写结果，转为待确认 |
| `PENDING -> REJECTED` | 条件更新，重复拒绝幂等 |
| `PENDING/APPROVED -> CANCELLED` | 按邮箱/Key 批量取消，不影响提交中 |
| `APPROVED -> CANCELLED` | 执行前授权重查失败 |
| `SUBMITTING -> CANCELLED` | 认领后、实际提交前授权重查失败 |

`SUBMITTING` 不代表发送成功；只有 Provider 返回提交结果后才进入 `SUBMITTED`。重复批准、重复重试和并发批准都由带 `status + version` 的条件更新收敛为一次实际提交：每次认领都会递增 `version`，持有旧版本的第二个执行者无法再次认领。授权重查与实际 Provider 调用之间仍存在不可完全消除的窗口；撤销发生在邮件已经交给上游之后时，只能在结果中记录为 `UNKNOWN`/`SUBMITTED`，不能撤回已提交的邮件。

## 6. 迁移与对接

- 新装 MySQL 使用 [01_schema.sql](../../backend/src/main/resources/db/mysql/01_schema.sql) 中的 `agent_send_request`、`agent_send_attachment`。
- 已运行 `03_mail_accounts.sql` 的旧库执行 [04_agent_send_approval.sql](../../backend/src/main/resources/db/mysql/04_agent_send_approval.sql)。
- H2 开发库由 `schema.sql` 自动初始化。
- A03.2 交付真实 `AgentKeyAuthorizer` 后，将 `smartmail.agent-keys.stub.enabled` 设为 `false`。在真实实现接入前，应用使用拒绝全部 Key 的兜底 Authorizer，保证现有 Gmail、QQ 和站内邮件仍可启动。撤销 Key 时应调用 `/internal/v1/agent/send-requests/cancel-by-key`。
- 非 `dev` profile 下若仍使用源码默认内部令牌，内部取消接口会返回 403；部署时必须配置独立的 `SMARTMAIL_INTERNAL_TOKEN`。空令牌同样拒绝。
- 附件总量由 `smartmail.agent-approval.max-attachment-total-bytes`（默认 20MB）限制，单附件仍受 `smartmail.attachment.max-file-size-bytes` 限制；JSON 请求体由 `max-request-bytes`（默认 32MB）限制。
- 旧库若执行过早期版本的 `04_agent_send_approval.sql`，重新执行当前脚本会通过 `ALTER TABLE` 把 `recipients_json` 升级为 `MEDIUMTEXT` 并重建 `(user_id, key_id, client_request_id)` 唯一键。
- A05 删除原生邮箱时调用 `/internal/v1/agent/send-requests/cancel-by-mailbox`，并继续复用 `mailboxId` 作为审批绑定资源 ID。
- A05 原生邮箱发信时实现 `AgentMailboxGateway` 的 `MailboxKind.NATIVE` 分支；审批、状态和取消语义不需要重写。

## 7. 已验证与待联调

当前自动化覆盖：三种发信规则、Key-only REST 到真实 `ProviderMailService` 的完整发信链路、绑定邮箱身份、审批持久化与附件快照、同长度附件篡改时拒绝提交、附件 MIME/文件名/总量/请求体校验、实际 MIME 头、幂等、Agent 状态查询与直发未知重试、列表/详情、批准、拒绝、撤销 Key、规则改为禁止/收紧、并发批准、版本令牌与结果清理、失败/未知重试、提交超时恢复、失败请求关闭、按邮箱/Key 取消、同邮箱两把 Key 独立撤销、内部令牌保护、越权访问和附件下载。真实 Gmail/QQ/项目邮箱投递仍需要授权测试账号与地址后单独留证。
