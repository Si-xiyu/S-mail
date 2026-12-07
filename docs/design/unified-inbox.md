# SMail 实施与验收记录

产品要求见 [CONTEXT.md](../../CONTEXT.md)，工作包顺序见[开发计划](../../开发计划.md)。本页记录代码能做到什么、已有哪一级验证、下一次联调要留下什么证据。

## 当前实现

| 范围 | 现有行为 | 待验证或实现 |
| --- | --- | --- |
| 工作台与站内链路 | 注册用户可通过 Web 工作台发站内信。列表与搜索支持查看账号来源，写信可选已连接账号，回复默认使用原邮件账号。 | 用真实 Gmail、QQ 和自有邮箱回归来源筛选、搜索、分页、附件与回复身份。 |
| Gmail 接入 | Java 已实现 Gmail API OAuth、同步、读取已导入邮件和提交发送。 | 真实账号完成授权、首次与增量同步、发送、撤销授权。 |
| QQ 与项目邮箱 | QQ 使用预设服务器。项目邮箱使用部署配置中的服务器和已预开通的地址。后端通过 IMAPS 同步、SMTPS 发信，已读与星标有远端更新路径。 | 真实 QQ 授权及收发。实现可配置的通用 IMAP/SMTP 并用另一种服务器配置验证。远端移动、归档和删除需要单独核对，现有对应条目操作主要更新本地状态。 |
| 自有地址与公网投递 | 已有项目域名连接入口；Core 已实现通过 SMail Server 创建/查询/同步/发信/永久删除原生邮箱，同址重建得到新身份。 | 真实项目域名、DNS、公网 25 端口下的 Gmail/QQ 双向互投、TLS/SPF/DKIM/DMARC 与真实 `550`。 |
| Agent 与检索 | 现有内置 Agent 可读取后端真实关键词检索结果并引用邮件条目。当前确认用于内置 Agent 白名单操作。 | 面向外部 Agent 的邮箱级 Key、按 Key 发信审批和审计。 |
| 持久化 | H2 用于本地开发；`01_schema.sql` 含原生邮箱表，`07_native_mail.sql` 为旧库增量升级。 | 已在本地 MySQL 8 验证新装、旧库升级与重启后数据/附件持久化；目标环境仍需复验。 |

## 已记录的本地证据

多账号统一收件箱的阶段记录中，Spring Boot 测试 45 项、前端测试 12 项、Agent 测试 45 项，且前端生产构建通过。回环 GreenMail 联调覆盖 SMTPS 提交、IMAPS 接收、中文正文与附件、重复同步去重、账号和附件隔离、远端已读更新。Gmail 接入有本地合约测试。以上是已有阶段记录，真实 Gmail OAuth、QQ 授权、公网双向收发和 MySQL 真机迁移仍需单独留证。

## 真实联调记录

每次验收记录 Git 提交、环境、脱敏账号或域名、操作步骤和结果。同一个场景优先同时保留正常路径和拒绝路径。

- **连接与同步**记录授权、增量同步、附件和断开连接；断开后检查远端操作是否停止。
- **公网邮件**记录发件侧提交、收件侧实际收到、回复及失败状态。删除邮箱时另保存 SMTP `RCPT TO` 的 `550 5.1.1` 结果。
- **邮箱级授权**用同一邮箱的两把不同权限 Key 验证拒绝、审批、直接发送和单独撤销，再验证完整地址确认删除与重建。

环境与命令见[运行与部署指南](../../RUNNING_GUIDE.md)。

## 原生邮箱 Core 接入（A05.1/A05.3 Core 侧/A05.4/A06.1）

提交：`73b568e`（契约与客户端）、`845ebb6`（按审查加固客户端）、`0fae508`（生命周期、删除、重建、同步与发信）。接口与删除时序见[原生邮箱 Core 集成契约](./native-mailbox-core-integration.md)，Server 契约见[Core 对接契约](./native-mail-core-contract.md)。

### 自动化结果

- `backend: mvn test`：62 项通过（`tests=62 failures=0 errors=0 skipped=0`）。其中原生邮箱客户端 7 项、生命周期集成 10 项；既有 Gmail/QQ/工作台/审批替身测试无回归。
- `NativeServerClientTest`：令牌、201/202/200 校验、错误 2xx 与空响应体视为 `SERVER_PROTOCOL_ERROR`、按地址 404、400 `ADDRESS_MISMATCH`、409 `MAILBOX_DELETING` 可重试、409 `ADDRESS_IN_USE` 不可重试、410、连接失败、幂等键、完整发信字段与附件 base64。
- `NativeMailboxLifecycleTest`：创建/列表/重复冲突/跨用户隔离、错误确认地址不改状态、删除失败保持 `DELETING` 并撤销 Key/取消审批、删除中断后重试仍隐藏条目并清理、逐表清理邮件/附件/分类/AI/待绑定附件并删除文件、同址重建新 Core/Server ID 与旧 ID `410`、同步读取附件、本地已读不被同步重置、跨页回填超过单轮上限、发信 `QUEUED→DELIVERED`、发信响应丢失后复用幂等键不重复 submission、创建响应丢失后用同一地址恢复。

### 真实 Server 本机回环联调

环境：macOS、JDK 21、MySQL 8（Homebrew）、真实 `dev/server` 进程（HTTP `127.0.0.1:8090`、SMTP `127.0.0.1:2525`、域名 `smail.local`、Relay 指向本地 SMTP sink `127.0.0.1:2526`）与 Core（MySQL profile、`127.0.0.1:8080`）。时间：2026-12-07。地址已脱敏为 `e2e-651117@smail.local`。

| 场景 | 实际结果 |
| --- | --- |
| 创建 | Core 返回 `200 ACTIVE`；Core ID 1 对应 Server UUID `ca361bed-…`，generation 1。 |
| 外部 SMTP 入站 | 本机 SMTP 客户端投递带附件邮件，Server 日志 `Stored inbound message …`；Core 同步 1 封，正文、附件（20 字节）可读。 |
| 错误地址确认删除 | `DELETE` 返回 `400`，邮箱仍为 `ACTIVE`。 |
| 正确地址删除 | 返回 `DELETED`、`revokedKeyCount=1`、`cancelledApprovalCount=1`、`purgedMailCount=1`；旧 Server ID `GET` 返回 `410 MAILBOX_DELETED`。 |
| 删除后 SMTP 拒收 | 对同地址 `RCPT TO` 返回 `550 5.1.1 User unknown`。 |
| 同址重建 | 新 Core ID 2、新 Server UUID `23c0536b-…`、generation 2；旧 Core ID `GET` 返回 `410`。新邮箱为空，重新投递后同步读到新主题。 |
| 原生发信 | Core 提交 `202`，本地邮件绑定 submission；轮询投递状态到 `DELIVERED`，Relay sink 收到主题与附件。 |
| MySQL 持久化 | 重启 Core 后仍列出新邮箱；旧 ID 仍 `410`；收件箱、发件箱和附件文件（`outbound.txt`，21 字节）均可读。 |
| 分类与归档 | 启用本地 Agent（规则回退、无 LLM Key）后，原生邮箱新邮件产生 `ai_analysis_task` 并执行成功，`mail_category_assignment.assignment_source='AI'`；工作台可把原生邮件移入 `ARCHIVE` 并按归档视图读回。 |

### MySQL 8 迁移结果

- 新装：执行当前 `01_schema.sql` 后 `native_mailbox`、`native_submission` 存在，`uk_native_active_address` 与 `uk_native_submission_idem` 索引正确。
- 旧库升级：用 `29a481d` 的旧 `01_schema.sql` 建库并写入 1 个邮箱连接（含 `enc:v1:` 凭据）、1 封邮件、1 条邮箱条目、1 条 Provider 映射、1 条附件记录；执行 `07_native_mail.sql` 后六项数据原样保留，`native_mailbox` 含 `purged_mails`，并在升级库上完成创建→入站→同步→删除→同址重建→发信全流程。
- 该结果只证明本地 MySQL 8；目标数据库版本、备份恢复与生产附件目录仍需按部署文档复验。

### 本轮缺口

- **A03/A04 真实服务适配未合入本分支**：删除钩子在集成分支应调用 `AgentKeyService.revokeAllForMailbox` 与 `AgentApprovalService.cancelByMailbox`；本分支的 `JdbcKeyApprovalHook` 只按实际表结构兜底，审批附件清理和完整状态机需联合验收。
- **公网互投未执行**：无真实项目域名、DNS、公网 25 端口和授权 Gmail/QQ 账号；本轮是本机真实 Server 回环，不是公网投递。
- **Gmail、QQ、第二种 IMAP/SMTP、多 Key 审批**：依赖 A01/A03/A04 与真实账号，未在本轮完成。
- **分类归档自动化**：本轮用本地 Agent 规则回退验证了分析任务、AI 分类来源和归档移动；真实 LLM 质量、自动归档规则和前端交互仍由 A03/A05.2 与真实模型配置验收。
- **工作台 UI 联调**：A05.2 前端由工作台工作包交付，本分支只提供 REST 契约与样例。

