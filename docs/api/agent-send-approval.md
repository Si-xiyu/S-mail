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
GET /api/v1/agent/key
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

`DIRECT` 成功返回立即提交结果；`APPROVAL_REQUIRED` 返回 `202` 和 `requestId`。待审批请求只有在用户批准并实际提交后才变为 `SUBMITTED`。样例见 [agent-send-direct.json](samples/agent-send-direct.json) 与 [agent-send-pending.json](samples/agent-send-pending.json)。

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

## 4. 后续章节

工作台列表、详情、批准、拒绝、重试、按邮箱取消和结果样例在 A04.2 实现后补齐。迁移脚本：新装库使用 `01_schema.sql`，旧库执行 `db/mysql/04_agent_send_approval.sql`。
