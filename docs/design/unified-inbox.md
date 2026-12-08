# SMail 实施与验收记录

产品要求见 [CONTEXT.md](../../CONTEXT.md)，工作包顺序见[开发计划](../../开发计划.md)。本页记录代码能做到什么、已有哪一级验证、下一次联调要留下什么证据。

## 当前实现

| 范围 | 现有行为 | 待验证或实现 |
| --- | --- | --- |
| 工作台与站内链路 | 注册用户可通过 Web 工作台发站内信。账号弹窗统一管理 Gmail OAuth、QQ 预设和自定义 IMAP/SMTP，连接前可测试收信发信；列表与搜索可查看账号来源，写信可选已连接账号，回复默认使用原邮件账号。 | 用真实 Gmail、QQ 和自有邮箱回归来源筛选、搜索、分页、附件与回复身份。 |
| Gmail 接入 | Java 已实现 Gmail API OAuth、首次/增量同步、正文与附件、提交发送和断开时撤销。 | 真实账号完成授权、首次与增量同步、发送、撤销授权。 |
| QQ 与项目邮箱 | QQ 使用预设 `imap.qq.com:993` / `smtp.qq.com:465`，项目邮箱使用部署配置；旧账号行继续按默认值解析。后端通过 IMAP/STARTTLS 或 IMAPS 同步，SMTPS/STARTTLS 发信，已读与星标有远端更新路径。 | 真实 QQ 授权及收发。远端移动、归档和删除需要单独核对，现有对应条目操作主要更新本地状态。 |
| 通用 IMAP/SMTP | 账号接口支持 `CUSTOM` 主机、端口和 SSL/STARTTLS/NONE，可先调用连接测试再绑定；用户自填主机默认禁止内网地址。同步游标包含文件夹与 UIDVALIDITY，历史回填分页推进，正文/MIME 失败保留可见占位并在后续同步补全。 | 用另一套非 QQ 服务器完成真实首次/增量同步、附件、发信和断开。 |
| 自有地址与公网投递 | `server/` 独立进程已实现原生邮箱地址分配、创建/查询/删除/重建、邮件与附件存储、SMTP 收件、发信提交和 Relay/直连 MX 投递；Core 已实现通过 Server 创建/查询/同步/发信/永久删除原生邮箱，同址重建得到新身份。本机协议、生命周期与 Core 回环通过。 | 真实项目域名、DNS、公网 25 端口和授权 Gmail/QQ 账号下的双向互投、TLS/SPF/DKIM/DMARC、删除后真实 `550`。 |
| 原生邮箱 Server | 内部 HTTP 契约、共享令牌认证、H2/MySQL schema、删除恢复、SMTP `RCPT TO` 拒收、可选 STARTTLS、发信幂等与提交/送达状态均已实现。旧内部 ID 的读取和删除重试有自动化覆盖。 | 与 Core 的 Key/审批撤销联动、真实删除后旧 Key 失效、真实公网投递与退信处理。 |
| Agent 与检索 | 内置 Agent 可读取真实关键词检索结果。A03 已提供邮箱级 Key 的签发、列出和独立撤销及外部 Agent 读取审计；A04 已提供三种发信规则、待审批持久化和工作台审批接口。 | 真实 Gmail、QQ 和项目邮箱上的 Key 读取与发信审批端到端联调。 |
| 持久化 | H2 用于本地开发；`01_schema.sql` 含原生邮箱、Key 与审计表；`07_native_mail.sql`、`06_agent_keys.sql` 为旧库增量升级。 | 已在本地 MySQL 8 验证原生邮箱新装、旧库升级与重启持久化；目标环境仍需复验。 |

## 已记录的本地证据

A04.1–A04.2 阶段新增后端测试覆盖 Key 校验、直发/审批/禁止三种规则、绑定邮箱身份、审批绑定与附件、幂等、批准/拒绝、撤销 Key、规则改为禁止、并发批准、失败/未知重试、按邮箱/Key 取消、越权与附件下载。测试使用 H2、`AgentMailboxGateway` 替身，以及无 Web 会话时走真实 `ProviderMailService`（仅 mock 上游 Gmail API）的用例；真实 Provider 投递待联调。

集成分支后端全量 188 项测试通过，包含 Gmail 合约与 OAuth 工作流、QQ/项目/自定义预设、TLS 属性、主机策略、UIDVALIDITY、重复同步、历史回填分页、正文/MIME 失败重试、凭据不落明文和上游切换隔离。A01 的自动化证据与真实账号清单见 [A01 第三方邮箱联调与验收记录](./a01-provider-verification.md)。真实 Gmail OAuth、QQ 授权、非 QQ 服务器收发和 MySQL 真机迁移仍需单独留证；本轮环境未提供这些真实凭据。

原生邮箱 Server 本轮记录：`server/` 的 29 个测试全部通过（`tests=29 failures=0 errors=0 skipped=0`）。测试覆盖创建、重复冲突、错误地址确认、删除幂等、删除中断恢复、claim 残留恢复、孤儿 claim 自愈、同地址重建、旧内部 ID `410`、入站 SMTP 投递、未知/删除后 `RCPT TO` `550 5.1.1 User unknown`、附件下载、Message-ID 去重、STARTTLS、Relay 回环送达、Bcc 不泄漏、UTF-8、部分送达 `PARTIAL`、多收件人并发删除 `451`、DATA 终止校验和投递失败状态。手工启动还验证了创建 → SMTP 投递 → 列表读取 → 未知 RCPT `550 5.1.1` → 删除 → 删除后 RCPT `550 5.1.1` → 旧 ID `410`。

本轮前端在原有 12 项测试上新增账号接入、Key/审批、原生邮箱、跨账号回归、会话隔离和竞态用例，共 53 项前端测试通过，`vue-tsc` 与生产构建通过。交互测试使用 API 替身覆盖 QQ 预设、自定义 IMAP/SMTP、连接测试、连接后同步、旧 PROJECT 重连、多把 Key、独立撤销、审批明细与决定、原生邮箱创建/地址确认删除/失败重试，以及来源筛选、分页、附件和回复账号。`npm run test:e2e` 另用真实 Chromium 加 API 替身跑通账号连接、PROJECT 重连、Key 签发、审批和原生邮箱创建/删除的浏览器链路。前端接口已按 `feature/v1-mail-providers`、`feature/v1-core-keys`、`feature/v1-send-approval`、`feature/v1-native-integration` 的最终契约对齐：`CUSTOM` provider、`/mail-accounts/test`、`/mailboxes/ACCOUNT/{id}/agent-keys`、`/agent/approvals` 和 `/native-mailboxes`。这些后端分支已由 `integration/v1-native` 依次合入，并在真实 Server + MySQL 上完成多 Key、审批、原生邮箱删除/重建的 API 级联合验收；集成分支合入本分支的版本是 `9ae6523`，本分支后续 `afbe944` 的复审加固提交待集成分支再次合入。真实 Gmail OAuth、QQ 授权、通用 IMAP/SMTP、公网域名和真实浏览器 Key/审批/原生邮箱链路仍需单独留证。

## 代码审查记录

本工作包使用本机 Codex CLI 作为独立 reviewer，由 DSH subagent 调度在独立只读 worktree 中审查。每轮审查覆盖提交、发现、修复和复测如下。

### 第 1 轮（A01.4 账号接入）

- 覆盖：`5ab1fcb` 相对 `29a481d`；结论 `REQUEST CHANGES`。
- 有效发现：旧 `PROJECT` 缺少重连入口；重连可能沿用上一账号密码/服务器；账号列表和邮件列表的迟到响应会覆盖新状态；测试与绑定请求字段不一致；测试结果可能对应已修改配置；「连接并同步」实际只绑定；QQ 预设可编辑、自定义端口未做整数范围校验；表单与账号行动作锁不共享；提交提前引入后续接口。
- 修复：`3bd2db3` 恢复 `PROJECT` 三字段重连，按账号重置表单并用 `formKey` 隔离；测试和绑定共用请求构造器；配置变化清除测试结果；QQ 参数固定、自定义端口校验 1–65535 整数；连接后直接用返回 ID 同步；`mailStore` 增加账号与邮件请求序号；新增真实 Chromium 回归。
- 复测：35 项前端单元测试、`vue-tsc`、生产构建、`npm run test:e2e` 通过。

### 第 2 轮（A04.3 Key/审批、A05.2/A05.3 原生邮箱）

- 覆盖：`29a481d..3bd2db3` 的 5 个提交；结论 `REQUEST CHANGES`。
- 有效发现：登出后权限状态未清，迟到响应可跨用户回写；新建原生邮箱后「发 Key」可能回退到第一条账号；迟到的签发响应可能把完整 Key 显示在另一邮箱；审批慢列表可覆盖已决定状态、单行处理锁可被并发覆盖；筛选计数与执行反馈不完整；`DELETING` 刷新后缺少继续删除入口；删除后账号、Key、审批和邮件缓存未同步；连接后同步依赖账号列表 GET，关闭弹窗可能遗留 busy；409 空响应体缺少明确提示。
- 修复：`6010b3c` 在登出/换用户时重置权限 store 并引入会话版本；签发结果按目标邮箱作用域展示；指定原生邮箱缺失时不再回退到其他账号；审批增加读取/决定版本保护、逐行处理中状态、邮箱筛选和独立待审批计数；`DELETING` 允许用同一内部 ID 继续删除；删除后清理账号与权限缓存并刷新邮件缓存；连接后直接用返回 ID 同步，关闭弹窗解除 busy；409 给出稳定占用提示。同时把前端接口对齐 `feature/v1-mail-providers`、`feature/v1-core-keys`、`feature/v1-send-approval`、`feature/v1-native-integration` 的最终契约。
- 复测：43 项前端单元测试、`vue-tsc`、生产构建、`npm run test:e2e` 通过。

### 第 3 轮（最终交付前）

- 覆盖：`29a481d..6010b3c`，在独立只读 worktree（`/tmp/smail-review-final`）中审查；结论 `REQUEST CHANGES`。
- 工具情况：Codex CLI 在读取 brief 后因账号用量上限返回 `You've hit your usage limit`，未产出审查正文（`review-3-output.md` 为 0 字节）。按用户指示改用 DSH 原生 subagent 完成独立审查，保留 Codex 模型与 DSH 配置不变。
- 有效发现：签发 Key 时若列表请求后发，一次性明文可能被序号逻辑永久丢弃；原生邮箱创建/删除完成后，操作期间启动的列表响应仍可把新行覆盖或把已删行恢复；删除原生邮箱未使在途审批列表失效；NATIVE 账号行仍暴露同步/断开/重新连接，可能绕过完整地址确认；`FAILED`/`UNKNOWN` 审批缺少契约中的重试入口；审批附件只能看文件名不能下载；另有审批详情慢响应覆盖决定、跨筛选待审批计数、loading 卡死、删除后邮箱筛选、provider 文案、原生 ID 标签/输入残留、大小写确认、登出残留和签发响应邮箱校验等 Minor。
- 修复：签发明文改为只受会话版本约束，列表用独立 mutation epoch，签发完成后再推进序号；原生创建/删除完成时再次推进列表序号；删除账号时递增审批序号、清理该账号全部详情和筛选；NATIVE 行在外部账号弹窗改为只读并引导到原生邮箱；新增审批重试和附件下载；审批详情增加请求序号与决定版本保护；跨筛选决定独立扣减待审批数；变更操作和登出复位 loading；删除确认发送规范化地址；登出清理用户设置、标签、视图、未读和详情缓存，详情/线程请求增加会话校验；签发响应校验 `mailbox.id` 与目标邮箱一致。
- 复测：51 项前端单元测试、`vue-tsc`、生产构建、`npm run test:e2e` 通过。新增用例覆盖签发与列表并发、错误邮箱 Key 响应、原生列表创建/删除竞态、删除与审批竞态、NATIVE 只读行、审批重试、附件下载和登出迟到详情。
- **最终复审**：同一 DSH 原生 subagent 复审 `6010b3c..9ae6523`，结论 `APPROVE WITH CHANGES`，确认上一轮 Blocker B1 与全部 Major M1–M5 已修复，无阻塞项；建议合并前处理原生列表 loading 卡死，并在真实后端合入后复核 NATIVE 字段门禁。
- 复审后加固：删除失败与在途列表组合时复位 `nativeLoading`；决定完成时推进审批 mutation；删除后拒绝在途签发/决定写回已删账号；详情失效改为按审批 ID 粒度；NATIVE 判定统一为 `provider=NATIVE` 或 `isNative=true`；登出复位 loading 并保护设置保存；修正附件 blob 清理时机。
- 最终复测：53 项前端单元测试、`vue-tsc`、生产构建、`npm run test:e2e` 通过。

## 本轮真实后端冒烟

- 环境：`feature/v1-mail-providers`（`15cb915`）的 Spring Boot + H2 开发配置，Java 21，端口 8080；本工作包前端经 Vite 代理到该后端。
- 已完成：通过 API 注册测试用户，真实 Chromium 登录工作台并打开邮箱账号弹窗；提交自定义 IMAP 测试后，后端返回 HTTP 500，页面显示「服务器内部错误」且「测试连接」按钮恢复可用。
- 结论：前端真实请求、错误反馈和 loading 解除路径可用；但 A01.3 的 `POST /mail-accounts/test` 对 `imap.qq.com`、`imap.gmail.com` 和 `127.0.0.1` 都返回 500，真实连接测试与收发被后端缺陷阻塞，需要 A01.3 修复后复测。
- 缺口：A03/A04/A05 后端分支尚未合入 `dev/main`；本次未用真实 Key、审批、原生邮箱和公网投递完成浏览器链路；真实 Gmail/QQ 凭据、测试域名和 SMTP `RCPT TO` 证据仍未取得。
- 集成分支证据（由集成组执行，非本工作包本轮命令）：`integration/v1-native` 合入 `dev/server`、A01.3、A03、A04 与本分支最新 tip 后，后端 188 项、Server 29 项、前端 54 项测试通过；真实 Server + MySQL 验证了同一原生邮箱三把 Key 的读取/禁止发信/逐封审批/直发、单独撤销、错误与正确地址删除、待审批取消、SMTP `550 5.1.1`、同址重建和重启持久化。该记录仍注明工作台 UI 与真实后端的 Key/审批/原生邮箱链路未做真实浏览器联调。
- 浏览器替身证据：`npm run test:e2e` 使用真实 Chromium 和按最终契约实现的 `e2e/mock-api.mjs`，覆盖账号连接、PROJECT 重连、Key 签发、审批详情/批准、原生邮箱创建、地址不一致拒绝和完整地址删除。替身不代表真实后端，合并后仍需按上面清单重跑。


## 集成分支联合验收（A03/A04/A05/A06）

分支 `integration/v1-native` 依次合入已验收的 `dev/server`、`feature/v1-mail-providers`、`feature/v1-core-keys`、`feature/v1-send-approval`、`feature/v1-mail-workspace`，并在集成分支补齐：

- A03 的 Key 存储实现 A04 的 `AgentKeyAuthorizer`：按原始 Key 校验，并在审批执行前按 Key ID 重查邮箱状态；
- A04 的删除钩子适配器（`@Order(0)`）调用 `AgentKeyService.revokeAllForMailbox` 和 `AgentApprovalService.cancelByMailbox`，兜底 SQL 钩子只在其后执行；
- 原生邮箱创建/删除/审批共用 `mail_account.id`；A03 的邮箱目录对 `DELETING/DELETED` 原生邮箱返回不存在，阻止签发新 Key 和读取；
- `/api/v1/agent/approvals` 使用工作台登录态，不被 Agent Key 过滤器拦截；
- 迁移统一为 03→04 审批→05 Provider→06 Key→07 原生邮箱→08 Provider 正文重试，并提供旧库升级脚本。

### 自动化复测

- 后端：`cd backend && mvn -q test`，188 项通过，0 failure，0 error。
- Server：`cd server && mvn -q test`，29 项通过，0 failure，0 error。
- 前端：`npm test` 54 项通过；`npm run build` 通过；`npm run test:e2e` 13 项真实 Chromium + API 替身通过。
- 原生专项：`NativeServerClientTest` 7 项、`NativeMailboxLifecycleTest` 12 项，覆盖创建/冲突、完整地址删除、失败重试、逐表清理、同址重建、跨页同步、发信幂等、响应丢失恢复。

### 真实 Server + MySQL 多 Key 审批联调

环境：macOS、JDK 21、MySQL 8、真实 Server（HTTP 8090、SMTP 2525、Relay 到本地 sink 2526）、Core（MySQL profile、8080）、本地 Agent。地址脱敏为 `final5-224804@smail.local`。

| 场景 | 实际结果 |
| --- | --- |
| 三把 Key | 同一原生邮箱签发只读 FORBIDDEN、APPROVAL_REQUIRED、ALLOWED 三把 Key。 |
| Agent 读取 | 只读 Key 读取 `ACCOUNT/{id}` 收件箱返回 200，读到初始入站邮件。 |
| 禁止发信 | 只读 Key 调用 `/agent/mail/send` 返回 403。 |
| 逐封审批 | APPROVAL Key 提交返回 202 + `requestId`；工作台批准后状态 `SUBMITTED`，Core 投递状态 `DELIVERED`。 |
| 直接发信 | ALLOWED Key 提交返回 200 并绑定本地邮件，投递状态 `DELIVERED`。 |
| 独立撤销 | 撤销只读 Key 后其读取返回 401，审批/直发 Key 自检仍为 200。 |
| 删除联动 | 错误地址返回 400；正确删除返回 `revokedKeyCount=2`、`cancelledApprovalCount=1`、`purgedMailCount=3`；旧 Server ID `410`；待审批变为 `CANCELLED`；旧 Key `401`；SMTP `RCPT TO` 返回 `550 5.1.1 User unknown`。 |
| 同址重建 | 新 Core ID 7、generation 2；旧 Core ID `410`；新只读 Key 读取重建后新邮件返回 200。 |
| 重启持久化 | Core 重启后仍列出重建邮箱、旧 ID 仍 `410`、收件箱与 Key 状态保留。 |

证据脚本：`scripts/e2e/native_key_approval_e2e.py`；本机证据 `/tmp/smail-e2e/full-evidence.json` 与 `/tmp/smail-e2e/full-persistence.json`。

### 联合验收缺口

- 真实 Gmail/QQ 账号、第二种真实 IMAP/SMTP 服务器、项目域名/DNS/公网 25 端口未提供；本轮公网方向仍以本机真实 Server + 本机 SMTP sink 代替，不冒充公网送达。
- 真实 LLM 质量与自动归档规则未执行；分类自动化在本轮用 Agent 规则回退验证。
- 工作台 UI 与真实后端的多 Key/审批链路未做真实浏览器联调；前端浏览器证据使用契约替身。


## 真实联调记录

每次验收记录 Git 提交、环境、脱敏账号或域名、操作步骤和结果。同一个场景优先同时保留正常路径和拒绝路径。

- **连接与同步**记录授权、增量同步、附件和断开连接；断开后检查远端操作是否停止。
- **公网邮件**记录发件侧提交、收件侧实际收到、回复及失败状态。删除邮箱时另保存 SMTP `RCPT TO` 的 `550 5.1.1` 结果。
- **邮箱级授权**用同一邮箱的两把不同权限 Key 验证拒绝、审批、直接发送和单独撤销，再验证完整地址确认删除与重建。

环境与命令见[运行与部署指南](../../RUNNING_GUIDE.md)。

## 原生邮箱 Core 接入（A05.1/A05.3 Core 侧/A05.4/A06.1）

提交：`73b568e`（契约与客户端）、`845ebb6`（按审查加固客户端）、`0fae508`（生命周期、删除、重建、同步与发信）。接口与删除时序见[原生邮箱 Core 集成契约](./native-mailbox-core-integration.md)，Server 契约见[Core 对接契约](./native-mail-core-contract.md)。

### 自动化结果

- `backend: mvn test` 在该阶段为 63 项通过；集成分支最终为 188 项。其中原生邮箱客户端 7 项、生命周期集成最终 12 项；既有 Gmail/QQ/工作台/审批测试无回归。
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

- **公网互投未执行**：无真实项目域名、DNS、公网 25 端口和授权 Gmail/QQ 账号；本轮是本机真实 Server 回环，不是公网投递。
- **Gmail、QQ、第二种 IMAP/SMTP**：依赖真实账号与外部服务器，本轮未完成。
- **多 Key 审批**：已在集成分支用真实 Server + MySQL 完成只读/逐封审批/直发/独立撤销联合验收，见下节。
- **分类归档自动化**：本轮用本地 Agent 规则回退验证了分析任务、AI 分类来源和归档移动；真实 LLM 质量、自动归档规则和前端交互仍由 A03/A05.2 与真实模型配置验收。
- **工作台 UI 联调**：A05.2 前端组件与浏览器替身测试已合入；真实后端 + 真实浏览器的 Key/审批/原生邮箱链路仍未联调。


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

## A03 阶段记录

A03.1 收敛列表、搜索、详情和附件的邮箱范围，读取不隐式标已读；A03.2 实现按邮箱签发、列出和独立撤销 Key；A03.3 提供外部 Agent 读取 REST、允许/拒绝审计，以及审批校验和按邮箱撤销全部 Key 的内部入口。接口样例见 [Agent Key 与外部读取 API](../api/agent-api.md)。测试覆盖同一用户不同邮箱、跨用户拒绝、Key 撤销隔离、撤销后校验、内部撤销入口和只读语义；真实 Gmail、QQ、项目邮箱的联调与原生邮箱适配后的联合验收仍需补录。

## A03 审查与验收记录

### 独立审查轮次

| 轮次 | 覆盖提交 | 方式与结果 | 发现与处理 |
| --- | --- | --- | --- |
| 首轮 A03.1 | `f3d8c63` | Codex CLI 0.174.0，read-only，exit 0 | 4 项有效发现：thread/path 未按邮箱范围、前端详情/附件未传 `accountId`、工作台 GET 经 `ensure` 写设置行、附件控制器既有测试回归；另接受 parentless 附件范围绕过和附件 403/404 不一致。除导航计数作为已知边界外均在 `e351095` 修复。 |
| 关键阶段 A03.2/A03.3 | `29a481d..ed22edd` | Codex 尝试 2 次 exit 1（账号用量限制），改用 DSH 原生 subagent 复核 | 发现 BLOCKER：外部 Key 过滤器覆盖 `/api/v1/agent`，可劫持内置 Agent 接口。另发现 MySQL 旧库升级、附件详情 URL、内部 token 默认值、撤销条件更新、生命周期审计、`starred=false` 等问题。修复见 `52b6ac5`。 |
| 最终交付前 | `29a481d..52b6ac5` | DSH 原生 subagent 独立复核 | 确认 BLOCKER 已修复；剩余 major 为旧 `InternalToolController` 在空白 token 配置下接受空 header，已在后续提交修复；同时补 04 升级索引幂等检查、非数字邮箱 ID 审计和测试。 |
| 修复验证 | `52b6ac5` + 后续修复 | DSH 原生 subagent 只读验证 | 路径隔离、旧接口会话行为、Key 读取范围、撤销、审计、迁移和测试均复核通过；后端 76 项、前端 13 项、生产构建通过。 |

Codex 关键阶段和最终审查失败日志在本机 `/tmp/codex-review-a0323*.log` 与 `/tmp/codex-review-final*.log`，包含 `You've hit your usage limit ... try again at Dec 8th, 2026 2:21 AM`。未覆盖 DSH/Codex 配置或模型；Codex 不可用后按约定改用 DSH 原生 subagent 完成独立复核。

### 自动化复测

- 后端：`cd backend && mvn -q test`，76 项通过，0 failure，0 error。包含 `AgentKeyApiIntegrationTest` 的 H2 REST 场景：同一用户两个邮箱、第二用户越权、Key 多把与独立撤销、外部列表/搜索/详情/附件范围、撤销后 401、内部校验、按邮箱撤销全部、审计 ALLOW/DENY、分页、已删除和 `NULL account_id` 条目排除、只读不标已读及显式标已读、旧内置 Agent 接口回归、`starred=false`、短错误 Key 不落审计和内部 token 拒绝。
- 前端：`npm test` 13 项通过；`npm run build` 通过。
- `git diff --check 29a481d..HEAD` 通过。

### 真实联调与缺口

- 本轮在 H2 上用现有邮箱数据模型完成 REST 验收，未使用真实 Gmail、QQ 或项目域名账号，因此服务商授权、真实同步、公网投递和 MySQL 8 执行仍待联调。
- 原生邮箱适配后需用同一 Key 契约补 `NATIVE` 邮箱的签发、读取、撤销和删除联合验收；当前 `MailboxRef` 已保留 `NATIVE` 类型，账号目录只解析 `ACCOUNT`。
- `/workspace/views` 导航计数仍是用户级汇总，不随 `accountId` 收敛；列表、搜索、详情、会话、路径和附件已收敛。
- Codex 最终审查受账号用量限制未完成；A03 的独立复核已由 DSH 原生 subagent 完成，但不等同于 Codex 签署。
- 旧 `InternalToolController` 的空白 token 问题已修复；非 dev 环境未设置 `SMARTMAIL_INTERNAL_TOKEN` 时内部接口应拒绝访问，部署需同时配置后端和 Agent。
