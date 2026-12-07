# A04.1–A04.2 Agent 发信与审批交付记录

本文记录工作包 A04.1–A04.2 的分支、提交、接口契约、数据库迁移、测试和联调结果。产品规则以 [CONTEXT.md](../../CONTEXT.md) 为准，工作包顺序见[开发计划](../../开发计划.md)。

## 分支与提交

- 分支：`feature/v1-send-approval`
- 基线：`dev/main`（29a481d）
- 提交：
  - `96a3d93` 建立 Agent Key 校验契约与发信权限替身
  - `7038ab0` 按 Key 发信权限接入 Agent 发信并持久化待审批请求
  - `591bc25` 交付工作台发信审批与条件更新执行状态机
  - `bb23f7d` 修复首轮审查发现的 Key-only 发信与审批竞态
  - `83cb455` 将提交结果绑定到认领版本并校验附件 MIME 快照
  - `db2ff29` 补齐直发恢复、失败关闭和输入边界
  - `7f4cc3c` 加固最终复审的规则收紧、迁移升级和展示一致性

## WBS 对应

| WBS | 交付 |
| --- | --- |
| A04.1 | `AgentKeyAuthorizer` 契约与替身；`GET /api/v1/agent/key`；`POST /api/v1/agent/mail/send` 按 Key 执行 `FORBIDDEN` 拒绝、`DIRECT` 提交、`APPROVAL_REQUIRED` 进入待审批；`GET /api/v1/agent/mail/requests/{id}` 与 `POST .../retry` 支持直发状态查询和失败/未知重试；使用 Key 绑定邮箱身份；复用现有 Gmail/QQ/IMAP-SMTP Provider 路径。 |
| A04.2 | `agent_send_request` / `agent_send_attachment` 持久化；工作台列表、详情、批准、拒绝、重试、取消、附件下载；内部按邮箱/Key 取消；条件更新状态机；执行前重查 Key 与绑定邮箱；附件快照校验；失败、结果未知和超时恢复。 |

## 接口

### Agent 侧

| 方法与路径 | 说明 |
| --- | --- |
| `GET /api/v1/agent/key` | `X-SMail-Key` 自检，返回绑定邮箱与发信规则 |
| `POST /api/v1/agent/mail/send` | 三种发信模式；待审批返回 202 + `requestId`，支持 `clientRequestId` 幂等 |
| `GET /api/v1/agent/mail/requests/{requestId}` | Agent 查询自己请求的状态与结果 |
| `POST /api/v1/agent/mail/requests/{requestId}/retry` | 直发失败/未知重试，未知需 `confirmResubmit=true` |

### 工作台侧

| 方法与路径 | 说明 |
| --- | --- |
| `GET /api/v1/agent/approvals` | 审批列表，支持 `mailboxId`、`status`、分页 |
| `GET /api/v1/agent/approvals/{requestId}` | 详情：收件人、正文、附件元数据与结果 |
| `POST /api/v1/agent/approvals/{requestId}/approve` | 批准并用服务端记录提交 |
| `POST /api/v1/agent/approvals/{requestId}/reject` | 拒绝 |
| `POST /api/v1/agent/approvals/{requestId}/retry` | 失败/未知重试，未知需 `confirmResubmit=true` |
| `POST /api/v1/agent/approvals/{requestId}/cancel` | 关闭待审批或失败/未知请求 |
| `POST /api/v1/agent/approvals/cancel-by-mailbox` | 按邮箱取消未执行审批 |
| `GET /api/v1/agent/approvals/{requestId}/attachments/{attachmentId}` | 下载审批附件 |

### Core 内部对接

| 方法与路径 | 说明 |
| --- | --- |
| `POST /internal/v1/agent/send-requests/cancel-by-mailbox` | A05 删除原生邮箱时取消未执行审批 |
| `POST /internal/v1/agent/send-requests/cancel-by-key` | A03 撤销 Key 时取消未执行审批 |

完整契约、状态迁移和 JSON 样例见 [Agent 发信与审批 API](../api/agent-send-approval.md) 与 [samples](../api/samples/)。

## Key 与邮箱绑定契约

```java
Optional<AgentKeyPrincipal> authenticate(String rawKey);
Optional<AgentKeyPrincipal> revalidate(String keyId);
```

`AgentKeyPrincipal` 包含 `keyId`、`userId`、`mailboxKind`、`mailboxId`、`mailboxEmail`、`sendPolicy`。A04 不保存原始 Key；审批记录保存 `keyId`、邮箱、收件人、正文、附件摘要和请求摘要。A03 合入真实 Key 存储后关闭 `smartmail.agent-keys.stub.enabled`；未接入前由拒绝全部 Key 的兜底 Authorizer 保证应用可启动。

## 数据库迁移

- H2 开发库：`backend/src/main/resources/schema.sql` 新增 `agent_send_request`、`agent_send_attachment`。
- MySQL 新装：`backend/src/main/resources/db/mysql/01_schema.sql` 同步新增两张表。
- MySQL 旧库升级：执行 `backend/src/main/resources/db/mysql/04_agent_send_approval.sql`（前提已执行 01/03）。
- 关键字段：`request_id`、`user_id`、`mailbox_id/kind/email`、`key_id`、`send_policy`、`payload_hash`、`recipients_json`、正文、`status`、`version`、`attempts`、结果和时间戳；唯一索引为 `(user_id, key_id, client_request_id)`。
- `04_agent_send_approval.sql` 末尾包含对早期版本表的 `ALTER TABLE ... MODIFY recipients_json MEDIUMTEXT` 和唯一键重建；可在已建表的旧库上重跑，执行前应备份并实测。

## 测试结果

命令：

```bash
cd backend
mvn test
```

当前结果：27 个测试类、100 项测试，0 failure、0 error、0 skipped。覆盖：

- Key 校验：直发、审批、禁止、缺失/未知/撤销、替身关闭时启动兜底。
- 发信模式：直发即时提交、逐封审批持久化、禁止拒绝、绑定邮箱身份、`clientRequestId` 幂等与冲突 409、直发失败后同 ID 重试、Agent 状态查询、直发未知确认重试。
- 审批绑定：邮箱/Key/收件人/正文/附件快照；附件下载；同长度附件被替换后拒绝提交；附件总量/MIME/文件名/null 元素校验。
- 状态机：批准、重复批准、并发批准、拒绝、拒绝后批准、批准后拒绝、撤销 Key、规则改为 FORBIDDEN、同邮箱两把 Key 独立撤销、版本令牌与结果清理、失败重试、未知确认重试、提交超时恢复、失败请求关闭、按邮箱/Key 取消、内部令牌保护、越权访问。
- Provider 路径：`ProviderMailServiceAgentSendTest` 在无 Web `UserContext` 时走真实 `ProviderMailService` 与附件绑定；`AgentSendProviderIntegrationTest` 从 Key-only REST 经真实 `AgentSendService`、`ConnectedAgentMailboxGateway`、`ProviderMailService`、附件绑定到 mock 的 Gmail API，验证实际发件身份、收件人、附件内容和 MIME。Gmail 合约测试覆盖 NOT_SUBMITTED/UNKNOWN 分类。
- 回归：现有 `ProviderWorkflowTest`、Gmail 合约、站内邮件、附件、搜索、工作台、鉴权等测试保持通过。

构建说明：`mvn package` 在本机因 `maven-jar-plugin:3.4.2` 无法从 Maven Central 下载而失败（HTTP 403 / TLS handshake），不是代码编译错误；`mvn test` 已完成主代码和测试代码编译。

## 真实联调

- 当前环境未提供可授权的 Gmail/QQ 测试账号、授权码或项目邮箱地址，因此未执行真实公网发信和收件方确认。
- 本轮真实路径验证到 Core 的 REST、Spring Security、`ProviderMailService`、附件绑定和 Provider 接口边界；Gmail 上游在测试中由 mock 代替。
- 真实联调时需使用授权测试账号，记录发件侧提交、收件方实际收到、失败/重试结果，并回归同一邮箱两把 Key 的直发、审批、撤销和越权拒绝。

## 代码审查

### 第 1 轮（首阶段 + 审批实现）

- 审查方式：DSH subagent 调用本机 Codex CLI，只读审查 `dev/main...591bc25`。
- 覆盖提交：`96a3d93`、`7038ab0`、`591bc25`。
- 主要发现与处理：
  - BLOCKER Key-only 直发在附件绑定处依赖 Web `UserContext`：改为显式用户绑定，并新增 `ProviderMailServiceAgentSendTest`。
  - BLOCKER A03 未接入且 stub 关闭时依赖注入失败：改为 `ObjectProvider` + 拒绝全部 Key 的兜底 Authorizer，并新增启动测试。
  - HIGH 撤销与提交竞态：Gateway 调用 Provider 前再次 revalidate；剩余不可消除窗口已在文档记录。
  - HIGH 并发重试复用旧确认 / 结果写入失败卡在 `SUBMITTING`：认领与完成绑定 `version`；超时转 `UNKNOWN` 并要求显式确认。
  - HIGH 附件快照可被替换：提交前校验归属、名称、大小、SHA-256、MIME。
  - MEDIUM 确定未提交被误报 `UNKNOWN`：新增 `MailSendException.Outcome` 类型化结果。
  - MEDIUM 并发 `clientRequestId` 冲突 500：回读归档请求，同内容返回原记录，异内容 409。
  - MEDIUM 内部取消默认令牌风险：非 dev profile 使用默认令牌返回 403。
  - LOW 认领后撤销响应不一致：重新读取状态并返回 409。
- 复测：`mvn test` 全量通过。

### 第 2 轮（关键阶段复审）

- 方式：按要求再次用 DSH subagent 调用 Codex；Codex CLI 启动后因账号用量配额（2026-12-08 02:21 前不可用）在模型请求阶段失败，两次重试均无产出，输出文件 0 字节，已如实记录。
- 替代：改用 DSH 原生 subagent 做独立 fallback 审查，覆盖 `dc79cee`。
- 主要发现与处理：
  - HIGH DIRECT 进入 UNKNOWN/SUBMITTING 后 Agent 和工作台都不可见/不可恢复：新增 Agent 状态查询与直发重试、提交超时恢复，并在 `db2ff29` 处理。
  - MEDIUM 重试认领后仍显示上一次 result/completed_at：认领时清理结果字段，读取时只对终态返回 `result_json`。
  - MEDIUM 内部令牌空值可绕过、dev 不读环境变量、默认 profile 保护口径：拒绝空令牌，dev 配置读取 `SMARTMAIL_INTERNAL_TOKEN`，继续对非 dev 默认令牌返回 403。
  - MEDIUM 附件/请求体无总量上限：增加附件总量和单附件编码长度限制，补边界测试。
  - MEDIUM `recipients_json` 可能超过 MySQL TEXT：改为 MEDIUMTEXT。
  - LOW payload hash 包含 policy、retry 规则不一致、非法 MIME/文件名/null 附件 500、取消终态 completed_at 不一致、普通 BusinessException 分类、IMAP transport 初始化失败、FAILED/UNKNOWN 无法关闭、clientRequestId 未按用户隔离：均在 `db2ff29` 修复或明确记录。
- 复测：`mvn test` 全量 89 项通过。

### 第 3 轮（最终交付前）

- 方式：Codex 配额仍不可用，按要求使用 DSH 原生 subagent 做最终 fallback 复审，覆盖 `db2ff29`。
- 结论：未发现 BLOCKER/HIGH；核心状态机、审批绑定、重复确认、撤销/身份变化、Key-only 路径和兼容性复核成立。
- 主要发现与处理（`7f4cc3c`）：
  - MEDIUM 旧库重跑 `04` 时 `CREATE TABLE IF NOT EXISTS` 不会升级 `MEDIUMTEXT`/唯一键：在 04 末尾增加受控 `ALTER TABLE`，可在旧库重跑。
  - MEDIUM Key 规则在途从 `DIRECT` 收紧为 `APPROVAL_REQUIRED` 时仍可能直发：`AgentOutgoingMessage` 携带发起时规则，Gateway 调用 Provider 前若当前规则不再是 `DIRECT` 则按未提交失败。
  - LOW 取消 FAILED/UNKNOWN 后仍返回旧 result/error：取消时清理结果字段，读取时校验 `result.status` 与顶层 `status` 一致。
  - LOW 工作台 cancel/detail 对 DIRECT 开放：cancel 收紧为逐封审批请求；直发状态/重试由 Agent 接口承接。
  - LOW JSON 请求体无 HTTP 层限制：新增 `AgentBodySizeFilter`（`max-request-bytes`，默认 32MB）和 `contentBase64` 长度约束。
  - LOW 邮箱断开时 clientRequestId 幂等先被 409 拦截：先查幂等记录，再解析当前邮箱。
  - LOW 附件实际 MIME 头与快照不一致：Provider 使用存储的 MIME 设置附件 Content-Type，并新增断言。
  - L5 旧 `payloadHash` 兼容：A04 尚未对外部署，现网无历史行；升级说明已记录 hash 口径变化。
- 复测：`mvn test` 全量 27 个测试类、100 项通过，0 failure/0 error/0 skipped。

## 缺口与后续

- A03.2 真实 Key 存储尚未合入；当前使用契约替身和拒绝全部 Key 的兜底实现。
- A04.3 工作台 UI、A05 原生邮箱发送网关（`MailboxKind.NATIVE`）尚未接入。
- 真实 Gmail/QQ/项目邮箱发信、MySQL 8 新装与旧库（含早期 04）升级、部署后路由隔离仍需联调留证；04 的 `ALTER TABLE` 升级路径尚未在真实 MySQL 执行。
- 真实 Gmail/QQ 的 NOT_SUBMITTED/UNKNOWN 分类已有合约测试但未对真实服务商故障注入。
- 审计目前保留请求与最近一次结果及 `attempts` 次数，没有逐次 attempt 历史；若验收要求保留每次失败/未知证据，需后续增加 `agent_send_attempt`。
- 撤销发生在邮件已交给上游之后的极小窗口无法回滚，只能通过结果状态和用户检查发件箱处理；真实 Key 存储若能与发送使用同一把锁，可进一步缩短窗口。
