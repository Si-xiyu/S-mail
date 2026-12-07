# SMail 实施与验收记录

产品要求见 [CONTEXT.md](../../CONTEXT.md)，工作包顺序见[开发计划](../../开发计划.md)。本页记录代码能做到什么、已有哪一级验证、下一次联调要留下什么证据。

## 当前实现

| 范围 | 现有行为 | 待验证或实现 |
| --- | --- | --- |
| 工作台与站内链路 | 注册用户可通过 Web 工作台发站内信。列表与搜索支持查看账号来源，写信可选已连接账号，回复默认使用原邮件账号。 | 用真实 Gmail、QQ 和自有邮箱回归来源筛选、搜索、分页、附件与回复身份。 |
| Gmail 接入 | Java 已实现 Gmail API OAuth、同步、读取已导入邮件和提交发送。 | 真实账号完成授权、首次与增量同步、发送、撤销授权。 |
| QQ 与项目邮箱 | QQ 使用预设服务器。项目邮箱使用部署配置中的服务器和已预开通的地址。后端通过 IMAPS 同步、SMTPS 发信，已读与星标有远端更新路径。 | 真实 QQ 授权及收发。实现可配置的通用 IMAP/SMTP 并用另一种服务器配置验证。远端移动、归档和删除需要单独核对，现有对应条目操作主要更新本地状态。 |
| 自有地址与公网投递 | `server/` 独立进程已实现原生邮箱地址分配、创建/查询/删除/重建、邮件与附件存储、SMTP 收件、发信提交和 Relay/直连 MX 投递。本机协议与生命周期测试通过。 | 真实项目域名、DNS、公网 25 端口和授权 Gmail/QQ 账号下的双向互投、TLS/SPF/DKIM/DMARC、删除后真实 `550`。 |
| 原生邮箱 Server | 内部 HTTP 契约、共享令牌认证、H2/MySQL schema、删除恢复、SMTP `RCPT TO` 拒收、可选 STARTTLS、发信幂等与提交/送达状态均已实现。旧内部 ID 的读取和删除重试有自动化覆盖。 | 与 Core 的 Key/审批撤销联动、真实删除后旧 Key 失效、真实公网投递与退信处理。 |
| Agent 与检索 | 现有内置 Agent 可读取后端真实关键词检索结果并引用邮件条目。当前确认用于内置 Agent 白名单操作。 | 面向外部 Agent 的邮箱级 Key、按 Key 发信审批和审计。 |
| 持久化 | H2 用于本地开发，仓库提供 MySQL 初始化和旧库升级脚本。 | 在目标 MySQL 上实测新装和升级，并核对附件与持久化恢复。 |

## 已记录的本地证据

多账号统一收件箱的阶段记录中，Spring Boot 测试 45 项、前端测试 12 项、Agent 测试 45 项，且前端生产构建通过。回环 GreenMail 联调覆盖 SMTPS 提交、IMAPS 接收、中文正文与附件、重复同步去重、账号和附件隔离、远端已读更新。Gmail 接入有本地合约测试。以上是已有阶段记录，真实 Gmail OAuth、QQ 授权、公网双向收发和 MySQL 真机迁移仍需单独留证。

原生邮箱 Server 本轮记录：`server/` 的 22 个测试全部通过（`tests=22 failures=0 errors=0 skipped=0`）。测试覆盖创建、重复冲突、错误地址确认、删除幂等、删除中断恢复、claim 残留恢复、孤儿 claim 自愈、同地址重建、旧内部 ID `410`、入站 SMTP 投递、未知/删除后 `RCPT TO` `550 5.1.1 User unknown`、附件下载、Message-ID 去重、STARTTLS、Relay 回环送达、Bcc 不泄漏、UTF-8、部分送达 `PARTIAL`、多收件人并发删除 `451`、DATA 终止校验和投递失败状态。手工启动还验证了创建 → SMTP 投递 → 列表读取 → 未知 RCPT `550 5.1.1` → 删除 → 删除后 RCPT `550 5.1.1` → 旧 ID `410`。

## 真实联调记录

每次验收记录 Git 提交、环境、脱敏账号或域名、操作步骤和结果。同一个场景优先同时保留正常路径和拒绝路径。

- **连接与同步**记录授权、增量同步、附件和断开连接；断开后检查远端操作是否停止。
- **公网邮件**记录发件侧提交、收件侧实际收到、回复及失败状态。删除邮箱时另保存 SMTP `RCPT TO` 的 `550 5.1.1` 结果。
- **邮箱级授权**用同一邮箱的两把不同权限 Key 验证拒绝、审批、直接发送和单独撤销，再验证完整地址确认删除与重建。

环境与命令见[运行与部署指南](../../RUNNING_GUIDE.md)。


## 原生邮箱 Server（本轮）

实现与契约：

- 选型、DNS、所需资源和外测缺口：[原生邮箱与 SMail Server 选型](./native-mail-server.md)
- Core 认证、接口、删除时序和重试语义：[Core 对接契约](./native-mail-core-contract.md)
- 本地启动、配置、SMTP 行为、测试与上线检查：[Server 说明](../../server/README.md)

### 已完成并实测

| 场景 | 本机结果 | 证据 |
| --- | --- | --- |
| 创建、按地址查询、重复创建 | 成功创建活动邮箱；重复地址返回 `409 ADDRESS_IN_USE` | `MailboxLifecycleTest` |
| 错误确认地址删除 | 返回 `400 ADDRESS_MISMATCH`，邮箱仍在 | `MailboxLifecycleTest` |
| 永久删除与幂等重试 | 返回 `200 DELETED`；同 ID 再删返回 `alreadyDeleted=true`；旧 ID `GET` 返回 `410 MAILBOX_DELETED` | `MailboxLifecycleTest` |
| 同地址重建 | 新内部 ID、generation=2、空邮箱；旧 ID 的邮件请求 `410` | `MailboxLifecycleTest`、`SmtpInboundTest` |
| 删除中断后重试 | 模拟 claim 已移除、状态 `DELETING` 后重建；旧 ID 删除不误删新邮箱 | `SmtpInboundTest.interruptedOldDeletionCannotDeleteRebuiltMailbox` |
| 入站 SMTP | 活动地址收信并落盘；同 `Message-ID` 去重；附件可读 | `SmtpInboundTest` |
| SMTP 拒收 | 未知地址和删除后地址在 `RCPT TO` 返回 `550 5.1.1 User unknown` | `SmtpInboundTest`、手工 `smtplib` |
| 多收件人并发删除 | 已接受多个 RCPT 后删除其中一个，DATA 返回 `451 4.3.0`，其余邮箱不落盘，等待发件方重试 | `SmtpInboundTest.deletingOneOfSeveralAcceptedRecipientsReturnsTemporaryFailureWithoutPartialStore` |
| DATA 后删除收件人 | 收到 354 后删除其中一个收件人，整封回滚返回 `451`，其他收件人也不落盘 | `SmtpInboundTest.deletingRecipientAfterDataCommandRollsBackAllRecipients` |
| 逐收件人重试 | 第一个收件人 4xx、第二个成功时，第二个不被饿死；首个重试耗尽只标记自己失败 | `OutboundRetryTest.temporaryFailureForOneRecipientDoesNotStarveAnother` |
| 框架错误映射 | 缺参数/错误类型返回 400，错误方法 405，未知路径 404，不再兜底 500 | `MailboxLifecycleTest.frameworkClientErrorsAreNotReportedAs500` |
| 不完整 DATA | 未收到 `.\r\n` 就断开连接时不写入邮件 | `SmtpInboundTest.incompleteDataTerminatorDoesNotStoreMessage` |
| STARTTLS | 配置 PKCS12 后 `STARTTLS` 握手并投递成功 | `SmtpTlsTest` |
| 发信提交与送达 | `POST .../messages` 返回 `202 QUEUED`，Worker 经 Relay 投递后 `DELIVERED`，对端邮箱读到正文和附件 | `OutboundSubmissionTest` |
| 部分送达 | 一个收件人成功、一个永久失败时整体 `PARTIAL`，成功收件人仍收到邮件；`recipientResults` 分别记录 | `OutboundSubmissionTest.partialDeliveryKeepsSuccessfulRecipientAndReportsFailure` |
| 提交失败 | Relay 不可达时先 `202`，重试耗尽后 `FAILED` 且 `deliveredAt=null` | `OutboundFailureTest` |
| 幂等与 Bcc | 相同 `Idempotency-Key` 不重复投递；Bcc 进入信封但不写入邮件头；中文主题正文正确 | `OutboundSubmissionTest` |

### 本机环境与命令

- 环境：macOS、JDK 21、Maven 3.9、H2 文件/内存库；本机无项目域名、DNS 权限、公网 25 端口和授权 Gmail/QQ 账号。
- 测试：`cd server && mvn test`。
- 手工复验（脱敏）：默认 `smail.local`、HTTP `8090`、SMTP `2525`；创建 `manual@smail.local`，用 Python `smtplib` 投递，API 读到 1 封；`ghost@smail.local` 返回 `550 5.1.1 User unknown`；删除后同地址再次返回 `550 5.1.1`；旧 ID `GET` 返回 `410`。

### 外测缺口与复验

- **Gmail/QQ 真实双向投递**：未执行。当前只由本机 SMTP 客户端模拟外部投递，以及 Relay 回环到本机 SMTP。
- **真实域名与 DNS**：未配置 MX、SPF、DKIM、DMARC、PTR；未验证云商 25 端口和 TLS。
- **Core 侧旧 Key/旧审批失效**：属于联合验收项，尚未在本仓 Core 中实现。契约要求 Core 在删除开始前 fail-closed 关闭 Key/审批，Server 返回 `200 DELETED` 且旧 ID `GET 410` 后才标记删除完成；联调时需验证旧 Key 请求被拒、旧审批执行被取消且不能再次提交。
- **真实删除后 `550`**：本机已验证；公网需用 `swaks --to <地址> --server <MX>:25 --quit-after RCPT` 复验，并保留 SMTP 响应。
- 复验步骤与 DNS 示例见[原生邮箱与 SMail Server 选型](./native-mail-server.md#5-外测复验步骤)。
