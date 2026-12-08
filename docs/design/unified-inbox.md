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

原生邮箱 Server 本轮记录：`server/` 的 29 个测试全部通过（`tests=29 failures=0 errors=0 skipped=0`）。测试覆盖创建、重复冲突、错误地址确认、删除幂等、删除中断恢复、claim 残留恢复、孤儿 claim 自愈、同地址重建、旧内部 ID `410`、入站 SMTP 投递、未知/删除后 `RCPT TO` `550 5.1.1 User unknown`、附件下载、Message-ID 去重、STARTTLS、Relay 回环送达、Bcc 不泄漏、UTF-8、部分送达 `PARTIAL`、多收件人并发删除 `451`、DATA 终止校验和投递失败状态。手工启动还验证了创建 → SMTP 投递 → 列表读取 → 未知 RCPT `550 5.1.1` → 删除 → 删除后 RCPT `550 5.1.1` → 旧 ID `410`。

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

## 代码审查轮次（Server）

### 第 1 轮 · 2026-12-07

- **覆盖提交**：`ab71741`、`2b27638`、`63bb8e3`、`af9da72`、`7e78e3a`、`e2d6ee1`、`f872e8d`（`dev/main..f872e8d`，55 文件）。
- **执行方式**：DSH `subagent` 工具启动独立 reviewer `codex-reviewer-1`，由它调用本机 Codex CLI（provider `openai`、model `gpt-6.2-sol`、`-s read-only`），保持现有 DSH/Codex 配置。
- **Codex 结果**：Codex 进程退出码 **101**，输出文件 0 字节；stderr 为 `responses_websocket failed to connect`、`Reconnecting...` 和 `failed printing to stderr: Resource temporarily unavailable`。**没有可引用的 Codex 最终报告**，未伪称成功。随后由该独立 reviewer 做只读人工核对，以下 findings 均来自 reviewer 人工审查/实测。
- **审查发现**：1 个 P1、12 个 P2；无 P0。
  - P1-1：一个收件人临时失败会 `break`，后续收件人从未尝试；重试耗尽时把未尝试收件人也标 `FAILED`。
  - P2-1：主题 >998 被数据库约束拒绝后误报 `409 CONFLICT`。
  - P2-2：DATA 后逐个收件人写入，后续收件人删除时前面已落盘却返回整封 `451`。
  - P2-3：入站唯一键之外的完整性错误处理不精确；MySQL `TEXT` 容量不足。
  - P2-4：缺参/类型错误/405/未知路径被兜底成 500。
  - P2-5：启动孤儿目录清理在数据库指向错误时可能不可逆删除邮件。
  - P2-6：chunked 请求可绕过请求体大小限制。
  - P2-7：SMTP 入站使用无界线程池/连接内存上限偏弱。
  - P2-8：入站未写 `Received`/`Return-Path`。
  - P2-9：MIME 单点解析失败会丢整封元数据；递归无深度上限。
  - P2-10：附件超过上限静默丢弃。
  - P2-11：出站 raw 终态不清理。
  - P2-12：`native_attachment(mailbox_id)` 缺索引。
- **修复提交**：`38d2c29`。
  - 逐收件人 `attempts`、`lastError`，临时失败不再 `break`；只有该收件人自身重试耗尽才 `FAILED`，已送达不重投。
  - DATA 后对全部收件人加锁并在单事务写入，任一删除则整封回滚 `451`；新增 `OutboundRetryTest`、`SmtpInboundTest.deletingRecipientAfterDataCommandRollsBackAllRecipients`。
  - 主题长度/数据库约束错误 → 400；Spring MVC 缺参/类型/405/未知路径 → 400/405/404；chunked 提交 → 413。
  - 增加 `lease_token` 防止过期 Worker 覆盖；终态清理出站 raw；入站附件超限 552；`Received`/`Return-Path`；MIME 深度与字段级容错；孤儿清理改为 `SMARTMAIL_NATIVE_CLEANUP_ORPHANS` 显式开关；附件 mailbox 索引与 MySQL JSON 列类型补齐。
- **复测证据**：`cd server && mvn test` → `tests=22 failures=0 errors=0 skipped=0`。手工启动（H2 新库、`smail.test`、HTTP 18090、SMTP 12525）验证：创建 → SMTP 投递 → 列表读取 → 原文含 `Received`/`Return-Path` → 未知 RCPT `550 5.1.1` → 删除 → 删除后 RCPT `550 5.1.1` → 同地址重建新 ID → 旧 ID `GET 410` → 旧 ID 删除重试 `alreadyDeleted=true` 且新邮箱仍 `200`；长主题 `400`、缺参 `400`、未知路径 `404`、chunked `413`。
- **仍未覆盖**：真实 Gmail/QQ 双向投递、真实域名/DNS/TLS/PTR、MySQL 真机、公网 25 端口；P2-7 的资源上限仍是“有界线程池 + 单连接超时”，未做流式落盘/按 IP 限流；MIME 已在字段级容错并限制深度，但单个损坏 part 仍可能跳过其兄弟 part；Core 旧 Key/旧审批失效仍属联合验收项。
### 第 2 轮 · 2026-12-07（最终交付前）

- **覆盖提交**：`f872e8d..3a17df1`（首轮修复 + 第二轮修复），并在完整 `dev/main..3a17df1` 上回归。
- **执行方式**：DSH `subagent` 工具启动 `codex-reviewer-2`，保持 provider `openai`、model `gpt-6.2-sol`、`-s read-only`。
- **Codex 结果**：Codex 进程退出码 **1**，`/tmp/codex-review-round2.txt` 0 字节；stderr 为 `responses_websocket failed to connect`、`failed to refresh available models` 和 `You’ve hit your usage limit ... try again at Dec 8th, 2026 2:21 AM`。**没有 Codex 报告**，未伪称成功；以下为 reviewer 人工只读核对与实测。
- **审查发现**：1 个 P1、11 个 P2；无 P0。
  - F1（P1，新增回归）：raw 文件读取 `IOException` 时 pending 收件人 attempts 不增长，submission 可永久 `QUEUED`。
  - F2：lease_token 只保护 submission 行，过期 Worker 仍可覆盖 recipient 状态。
  - F3：无 Message-ID 时 raw 含随机 `Received` UUID，去重失效。
  - F4：envelope 头把大小推过上限时返回 451 而非 552。
  - F5：旧 MySQL 库 `TEXT→LONGTEXT` 与新列/索引缺升级脚本。
  - F6：`attachments:[null]` 返回 500。
  - F7：按地址查询非法 localPart 返回 404 而非 400。
  - F8：chunked/552/lease/终端 raw/无 Message-ID 等缺自动化或归档证据。
  - F9：入站仍全量内存缓冲，未流式落盘/按 IP 限流。
  - F10：并发 DELETE 可能返回 `alreadyDeleted=false`。
  - F11：终态 raw 清理有崩溃窗口。
  - F12：`text/plain; name=` 无 disposition 被并入正文。
- **修复提交**：`3a17df1`。
  - raw 读取失败时递增所有 pending 收件人 attempts，按 `max-attempts` 进入 FAILED。
  - recipient 更新加入 `lease_token` 条件；新增 lease 过期旧 Worker 不得覆盖的测试。
  - 去重键使用添加 `Received` 前的原始消息字节；新增无 Message-ID 重投测试。
  - 入站 envelope 头导致超限映射 552；新增大小 552、附件数 552、chunked 413 测试。
  - 新增 `02_native_mail_upgrade.sql`（lease_token、attempts、LONGTEXT、附件索引）；README 列出升级命令。
  - null 附件、非法 localPart 查询、并发 DELETE alreadyDeleted、终端 raw 启动清理、命名 text 附件分类修复。
- **复测证据**：`cd server && mvn test` → `tests=29 failures=0 errors=0 skipped=0`。新增测试：`OutboundRawFailureTest`（raw 缺失终态、lease 过期保护）、`SmtpLimitTest`（552）、`SmtpInboundTest`（无 Message-ID、命名 text 附件、附件 552）、`MailboxLifecycleTest`（DELETING 重试、非法 localPart）、`OutboundSubmissionTest`（chunked 413、null 附件）。手工启动最终版本再次验证：创建 → SMTP 投递 → 原文含 `Received`/`Return-Path` → 未知 RCPT `550 5.1.1` → 删除 → 删除后 RCPT `550 5.1.1` → 同地址重建 → 旧 ID `410` → 旧 ID 删除重试 `alreadyDeleted=true` 且新邮箱 `200`；非法地址查询 `400`、chunked `413`。
- **仍未覆盖**：F9 资源上限仍为“有界线程池 + 单连接超时”，未流式落盘/按 IP 限流；F8 的 lease 并发压测、真实进程崩溃恢复仍以单元/顺序测试为主；MySQL 真机迁移未执行；真实 Gmail/QQ/公网 DNS/25 端口/Core 旧 Key 与审批失效仍属外测/联合验收。
### 第 3 轮 · 2026-12-07（最终修复后 DSH 复审）

- **覆盖提交**：`e57acd6..38b394f`（第二轮修复后的最终代码），并在完整 `dev/main..38b394f` 上回归。
- **执行方式**：Codex 因 usage limit/网络不可用，改用 DSH 原生 subagent。首次 `final-reviewer` 未产出结果即失败；重试的 `final-reviewer-2` 完成只读审查。无 Codex 输出，未伪称。
- **审查发现**：1 个 P1、11 个 P2；无 P0。
  - P1-1：552 后的 `drainData()` 无总字节/时长上限，恶意连接可长期占用 SMTP worker。
  - P2-1：lease 测试只覆盖 submission 行，未直接覆盖 recipient 行。
  - P2-2：MySQL 升级脚本不可重入，`recipients_json MODIFY` 丢 `NOT NULL`。
  - P2-3：envelope 头使恰好达 SIZE 上限的邮件被 552。
  - P2-4：所有 chunked 提交一律 413，未在契约声明。
  - P2-5：契约正文/附件超限同时写 400 与 413。
  - P2-6：顶层 `text/plain; name=` 正文可能被误判为附件。
  - P2-7：并发 DELETE 未真并发；purge 竞争可能 503。
  - P2-8：终态 raw 启动清理只取前 1000 条。
  - P2-9：未断言已送达收件人只投递一次。
  - P2-10：命名内联附件的 `inline` 恒 false。
  - P2-11：`SmtpSession` 死分支与重复 import。
- **修复提交**：`38b394f`。
  - `drainData` 限制 5 秒/邮件上限 +64KiB，并设置短读超时，超限关闭连接。
  - 增加 recipient 级 lease 直接测试；入站大小按添加 Received/Return-Path 前的原始 DATA 计算；命名 text part 仅在非顶层/非正文时按附件处理；inline 按 disposition/Content-ID；删除死分支/重复 import。
  - 终端 raw 启动清理分页并清空 `raw_path`；删除目录对并发已完成幂等。
  - 升级脚本补 `NOT NULL` 与一次性执行说明；契约统一为大小超限 413、数量超限 400，chunked 提交 413。
- **复测证据**：`cd server && mvn test` → `tests=29 failures=0 errors=0 skipped=0`。新增/加强断言：recipient 级 lease 旧 token 更新为 0、已送达 good 地址计数为 1。最终 29 项通过，P1-1 已关闭。
- **仍未覆盖**：F9 入站全量内存缓冲/按 IP 限流未实现；真实 Gmail/QQ、真实 DNS/TLS/PTR、公网 25、MySQL 真机升级、Core 旧 Key/旧审批失效仍为外测/联合验收；并发 DELETE/多实例/崩溃恢复仍以顺序或单进程测试为主。

### 后续审查约定

自 2026-12-07 起，后续阶段的 diff、回归和修复复审统一使用 **DSH 内置 subagent（reviewer 选 DeepSeek）**；不再按阶段调用 Codex。Codex 仅由主会话用于**最终集成成果的总验收**。已完成的第 1–3 轮不因此重复审查。每轮仍记录覆盖提交、发现、修复和复测证据；工具调用失败如实记录。
