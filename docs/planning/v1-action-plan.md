# SmartMail V1 Action Plan — 项目审查、技术决策与渐进式重构方案

> 本文档依据 [开发计划.md](../../开发计划.md) 第 25 节与第 28 节要求，基于对当前仓库（分支 `feature/full-implementation`，基准提交 `a401b46`）的真实源码与已执行测试结果编写。明确区分**已验证实现**、**部分实现**、**Mock/降级占位**与**待实施规划**。

---

## A. Current Project Audit（项目现状深度审计）

### 1. 架构与工程基线概览

SmartMail 当前采用 **Vue 3 + Spring Boot 3 + Python FastAPI** 三服务架构，开发/测试环境运行于 **H2 内存库（`MODE=MySQL`）**，生产目标数据库为 **MySQL 8**。

**最近一次全量验证结果（提交 `a401b46` / `5863913`）**：
- **Python Agent**（`agent/`）：`pytest -v` — **45 passed, 10 subtests passed**
- **Spring Boot Backend**（`backend/`）：`mvn clean test package` — **42 tests run, 0 Failures, 0 Errors**
- **Vue 3 Frontend**（`frontend/`）：`npm run test` — **5 test files / 12 tests passed**；`npm run build`（`vue-tsc -b && vite build`）通过

### 2. 模块完成度与真实源码证据

| 模块 | 完成状态 | 源码与测试证据 | 客观评价 |
|---|---|---|---|
| **认证与安全边界** | 已实现并通过测试 | `AuthController`、`AuthService`、`TokenService`、`AuthTokenFilter`、`TokenBlacklistService`、`SecurityConfig`、`AuthServiceAndSecurityTest` | 注册/登录/刷新/黑名单注销闭环完整，但 `SecurityConfig` 对 Filter 链设置 `permitAll()`，依赖 `AuthTokenFilter` + 各 Service 显式 `UserContext.requireUserId()`，缺少路由级强制鉴权兜底。 |
| **用户配置与 BYOK LLM** | 已实现并通过测试 | `UserSetting`、`UserSettingService`、`ApiKeyCryptoService`（AES-GCM `enc:v1:`）、`UserController`、`UserLlmSettingsTest` | 已去掉服务端默认 API Key 硬编码，支持每用户 AES-GCM 加密存储 OpenAI-compatible 凭据与连通性测试。 |
| **站内邮件收发与线程** | 已实现并通过测试 | `MailController`、`MailService`、`MailMessage`、`MailRecipient`、`MailServiceSecurityAndThreadTest` | 支持站内 To/CC/BCC 去重、父子线程与路径追溯，但 `MailService.send()` **写死通过 `SysUserMapper.findByEmail()` 投递**，无法接入外部邮箱。 |
| **邮箱条目与工作台视图** | 已实现并通过测试 | `MailboxController`、`MailboxService`、`MailboxItemMapper`、`WorkspaceController`、`WorkspaceService`、`WorkspaceServiceBehaviorTest` | 已实现 `MailMessage` 与 `MailboxItem` 分离及 Workspace 聚合 DTO；但表结构缺失 `account_id`、`provider_type` 与远端游标字段。 |
| **搜索与高级筛选** | 已实现（Level 1 关键词） | `SearchService`、`MailboxItemMapper.searchByKeyword` / `searchAdvanced`、`SearchServiceBehaviorTest` | 使用 SQL `LOWER(...) LIKE '%kw%'` 实现真实关键词/发件人/已读/日期过滤，**未接入全文索引或向量检索**，且暂无 `accountId` 筛选。 |
| **附件管理** | 已实现并通过测试 | `AttachmentController`、`AttachmentService`、`PendingAttachment`、`MailAttachment`、`AttachmentServiceTest` | 上传/绑定/下载/路径防穿越均已验证；暂未支持解析外部 MIME 邮件与内嵌 `cid:` 资源。 |
| **异步 AI 分析流水线** | 已实现并通过测试 | `AnalysisService`、`AnalysisTaskScheduler`、`AiAnalysisTask`、`MailAiResult`、`AnalysisServiceBehaviorTest` | 基于数据库任务表 + Spring Scheduler 异步批处理、去重与 3 次失败重试；但触发入口目前仅绑定站内 `MailService.send()` 与手动重分析。 |
| **AI 写作 / 润色 / 简报 / 发前检查** | 已实现并通过测试 | `AiWritingController`、`writing_service.py`、`ComposeDialog.vue`、`DailyBriefingCard.vue`、`PreSendCheckModal.vue`、`AiWritingFeatures.spec.ts` | BYOK LLM + 规则降级双轨运行；发前检查与每日简报功能完备。 |
| **Agent 与 Internal Tool API** | 部分实现（含可控降级） | `AgentController`、`AgentFacadeService`、`InternalToolController` (`/internal/v1/tools`)、`InternalToolService`、`agent/app/services/tool_router.py`、`agent/app/services/agent_loop.py`、`rag_tool.py` | 1. 敏感写操作有服务端绑定 `PendingAction` 校验；<br>2. `rag_tool.py` 优先调后端 `/internal/v1/tools/mail-search` 真实检索，但若 `user_id <= 0` 或后端调用失败会静默回退到 `mock_records`；<br>3. 缺少 `list_accounts` 等多账户工具与防 Indirect Prompt Injection 清洗边界；<br>4. 不支持直接创建真实发送/永久删除动作闭环。 |
| **Vue 3 AI 工作台** | 已实现并通过测试 | `MailApp.vue`、`Sidebar.vue`、`MailList.vue`、`MailDetailDrawer.vue`、`EmptyReadingPane.vue`、`UiRedesign.spec.ts` | 完成 Notion/Linear 风格三栏布局、Light/Dark 主题、现代登录注册页；但**API 请求仍集中在 `client.ts` 直接调用 `axios`（缺少 Transport Boundary 抽象）**，且尚无多账户引导与切换 UI。 |
| **外部邮箱接入（Gmail / QQ）** | **尚未实现** | 仅见于 `开发计划.md` 与 `docs/design/unified-inbox.md` | 缺少 `mail_account` 表、`MailProvider` 抽象、Google OAuth 2.0、Gmail Sync 与 IMAP/SMTP 实现。 |
| **自有域名 Mail Server & DNS** | **尚未实现** | 无服务端邮件基础设施配置 | `demo@smartmail.local` 为虚拟站内域名，无法与 Gmail / QQ 互联网互通。 |
| **数据库迁移管理** | **技术债 / 双轨漂移** | `schema.sql` 与 `db/mysql/01_schema.sql` 两份独立文件，`db/migration/` 仅 `.gitkeep` | 尚未引入 Flyway/Liquibase；手工维护 H2 与 MySQL 两套脚本，极易出现字段漂移。 |

### 3. 技术债务与新旧文档冲突

1. **双轨 Schema 风险**：`backend/pom.xml` 未集成 Flyway，`schema.sql`（H2）与 `db/mysql/01_schema.sql`（MySQL）独立维护。
2. **新旧需求冲突**：
   - 已失效旧限制：仅站内通信、不接真实外部邮箱、不部署公网服务器、全局问答可用 Mock 数据、注册邮箱即唯一登录身份。
   - 当前仓库补充约束：[docs/design/unified-inbox.md](../design/unified-inbox.md) 明确要求首轮优先用通用 IMAP/SMTP + 应用专用密码跑通外部邮箱并支持断开后只读保留历史；[开发计划.md](../../开发计划.md) 进一步明确 **V1 必须覆盖 Gmail（OAuth 2.0）+ QQ（IMAP/SMTP）+ 自有域名互联网双向通信 + 公网部署**。二者已在最新决策中统一收敛。
3. **跨语言契约手工同步**：Java DTO、Python Pydantic Schema（`agent/app/schemas/`）与 TypeScript 类型（`frontend/src/types/mail.ts`）目前手工维护，缺乏单一真相源约束。
4. **`rag_tool.py` Mock 降级风险**：`agent/app/services/rag_tool.py` 第 55–88 行在后端检索异常时返回两条英文 `MOCK` 假邮件，公网产品化前必须显式告警或禁用静默 Mock 伪装。

### 4. 现有站内模型对互联网邮件的 6 大结构性限制

1. **身份耦合**：`sys_user.email`（`UNIQUE`）同时充当登录账号与唯一发信/收信邮箱地址，无法让同一用户挂载 Gmail + QQ + 多个自有邮箱。
2. **投递耦合**：`MailService.send()` 直接用 `SysUserMapper.findByEmail()` 查库投递，不存在 `MailProvider` 路由抽象。
3. **缺少外键与外部标识**：`mail_message` 的 `sender_id NOT NULL` 无法表示外部发件人；缺少 `account_id`、`provider_type`、`provider_message_id`、`provider_thread_id`、`rfc_message_id`。
4. **缺少远端文件夹与游标**：`mailbox_item` 仅支持站内 5 个固定字符串文件夹（`INBOX/SENT/DRAFTS/JUNK/TRASH`），无 `provider_folder_id`、`provider_label_ids`、`remote_version`、IMAP `UIDVALIDITY` 或 Gmail `historyId`。
5. **投递状态缺失**：`mail_recipient.delivery_status` 仅有站内 `DELIVERED` / `FAILED`，无法表达 SMTP `QUEUED` / `SUBMITTED` / `DEFERRED` / `BOUNCED`。
6. **MIME 与正文缓存限制**：当前直接存纯文本/HTML，未区分元数据缓存与按需正文拉取（`cache_status`），也未处理外部邮件 `cid:` 内嵌资源及异常编码头。

### 5. 外部接入障碍与公网部署安全风险

- **Gmail 接入障碍**：Google Cloud Project、OAuth Consent Screen 审核（`gmail.readonly`/`gmail.modify`/`gmail.send` 属 Restricted Scopes，未过审前仅限测试用户白名单 ≤ 100 人）、公网 HTTPS Callback URI。
- **QQ 邮箱接入障碍**：必须使用 16 位邮箱授权码（不可用 QQ 密码）、TLS/STARTTLS 端口兼容性、IMAP `UIDVALIDITY` 变更处理、SMTP 发信后是否自动入 `Sent Messages` 去重问题。
- **自有 Mail Server 障碍**：云主机 TCP **25 端口入/出站封禁**（国内及主流公有云默认封禁 25 出站）、公网 IP **PTR（rDNS）** 权限、域名未备案导致 80/443 不可用（若用中国大陆节点）、DKIM/DMARC 信誉冷启动。
- **公网部署高危风险（上线前必清零）**：
  1. `application.yml` / `application-dev.yml` / `application-mysql.yml` 中存在默认开发密钥（`smartmail-dev-secret-change-me`、`smartmail-prod-secret-change-me`、`smartmail-internal-dev-token`、`123456` 数据库密码），若直接暴露公网会导致 JWT 伪造与 AES 凭据解密；
  2. `application-dev.yml` 默认开启 `demo-seed.enabled=true` 与 `/h2-console`；
  3. Python FastAPI `agent/` 服务与 MySQL 若未通过内网隔离与防火墙封堵端口，存在未授权直连风险；
  4. `ApiKeyCryptoService` 默认密钥若在生产未强制注入 `SMARTMAIL_SECURITY_ENCRYPTION_SECRET`，会导致加密邮箱凭据可被默认密钥破译。

---

## B. Updated Product Scope（更新后的产品范围）

| 层级 | 纳入功能范围 |
|---|---|
| **V1 Must Have（必交付，不降级）** | 1. **应用用户与邮箱账户分离**（对齐 `Mail-0/Zero` 方式 B：保留 `email` 登录，注册不自动发邮箱，支持 `0..N` 邮箱 + `default_account_id`）；<br>2. **统一 `MailProvider` 抽象层**（`SmartMailProvider`、`GmailProvider`、`ImapSmtpProvider`）；<br>3. **Flyway 统一 Schema 基线**（H2 + MySQL 共用 `V1` 及后续增量脚本）；<br>4. **Gmail 真实接入**（Web OAuth 2.0 + Gmail API 读写/发信/附件 + History API 增量同步）；<br>5. **QQ 邮箱真实接入**（通用 `ImapSmtpProvider` + 16 位授权码 + TLS + UID 同步与 SMTP 收发）；<br>6. **SmartMail 自有域名邮件服务器**（成熟方案集成 + 真实 DNS/MX/SPF/DKIM/DMARC/TLS + 与 Gmail/QQ 互联网双向通信）；<br>7. **AI Unified Inbox 工作台**（多账户引导与管理、跨账户列表/筛选/搜索/来源标识/回复匹配发件人）；<br>8. **AI Plugin 适配真实多源邮件**（BYOK、摘要/分类/Junk/写作/简报/发前检查、Agent 结构化权限与二次确认、开关可降级）；<br>9. **RAG Level 1 真实检索**（真实多条件关键词检索 + 可追踪邮件引用，禁止生产环境 Mock 冒充）；<br>10. **公网 HTTPS 部署与生产安全加固**。 |
| **V1 Should Have** | 分层同步（元数据优先、历史正文/附件按需加载）、两段式安全解绑（保留只读 vs 彻底清缓存）、RAG Level 2（MySQL 全文索引 / BM25 相关性排序）、基础邮件投递监控与健康检查。 |
| **V1 Optional** | RAG Level 3（Hybrid Retrieval = BM25 + Embedding + RRF）、Outlook/163 其他第三方 Adapter、IMAP `IDLE` 实时推送。 |
| **V2 Scope（课后产品化）** | Vue 3 + Electron + Node.js/TypeScript Core & Agent + SQLite (FTS5) + OS 安全凭据存储 + 官方 TypeScript MCP Server，发布 Windows / macOS 开源桌面安装包。 |
| **Deferred Decisions** | V2 是否继续运营自有 Mail Server、是否保留 Web 版、V1→V2 渐进替换 vs 重写 Core、TS Agent 框架选型（Vercel AI SDK / LangChain.js / 自研）、SQLite 向量扩展、开源协议选型。 |
| **Superseded（已失效需求）** | 仅站内邮件通信、不允许外部邮箱接入、不部署公网、全局问答长期使用 Mock 数据、用户账号与邮箱地址 1:1 强绑定。 |

---

## C. Feature Completion Matrix（功能完成矩阵）

| ID | 功能 | 当前状态 | 缺失内容 | 优先级 | 前置依赖 | 验收标准 |
|---|---|---|---|---|---|---|
| F-01 | 应用账户体系 | 已实现（1:1 旧模型） | 需补充 `default_account_id`；注册保持不自动发邮箱 | P0 | 无 | 注册成功默认拥有 0 个 `mail_account`，可正常登录进入新手引导 |
| F-02 | Mail Account 管理 | **未实现（Phase 1 交付）** | `mail_account` 表、AES-GCM 凭据封装、开通自有邮箱、默认账户、两段式解绑 | P0 | F-01 | 单用户可绑定/解绑多个账户；`purgeData=false` 保留只读，`true` 级联清理；越权返回 403/404 |
| F-03 | Mail Provider 抽象 | **未实现（Phase 1 交付）** | `MailProvider` 接口、`ProviderCapabilities`、`MailProviderRegistry`、`SmartMailProvider` | P0 | F-02 | `MailService.send()` 通过 Registry 路由；Gmail/IMAP 占位返回真实能力描述与 501 |
| F-04 | Gmail OAuth 2.0 | 未实现（Phase 2） | Google OAuth 授权流、回调处理、Token 自动刷新与撤销 | P0 | F-02, Google Cloud | 用户完成浏览器授权后加密落库 Token，过期可自动刷新，撤销后清理凭据 |
| F-05 | Gmail Sync & 收发 | 未实现（Phase 2） | Gmail API 读写/线程/Label/附件/发信、`historyId` 增量同步 | P0 | F-03, F-04 | 收发真实 `@gmail.com` 邮件，状态双向同步，支持限流重试与游标恢复 |
| F-06 | QQ IMAP 同步 | 未实现（Phase 3） | 通用 `ImapSmtpProvider`、`UID`/`UIDVALIDITY` 游标、MIME 与附件解析 | P0 | F-03 | 使用邮箱+16 位授权码接入 QQ，同步文件夹与历史邮件无重复 |
| F-07 | QQ SMTP 发信 | 未实现（Phase 3） | TLS SMTP 发信、To/CC/BCC/附件、`Sent` 防重复 | P0 | F-03, F-06 | 通过 SmartMail 用 QQ 邮箱向外部真实邮箱发信成功 |
| F-08 | 自有 Mail Server | 未实现（Phase 4） | 选定邮件服务部署与管理 API / IMAP-SMTP 对接 | P0 | F-03, 公网服务器 | 邮件服务器独立运行，`SmartMailProvider` 通过契约接入收发 |
| F-09 | 自有域名与 DNS | 未实现（Phase 4） | 合法域名、A/MX/SPF/DKIM/DMARC/PTR 与 TLS 证书 | P0 | 域名+云主机 | 外部 `dig`/邮件头校验 SPF/DKIM/DMARC 通过 |
| F-10 | 互联网双向投递 | 未实现（Phase 4） | 入站/出站投递队列、退信解析、防重发、反滥用限流 | P0 | F-08, F-09 | 跑通 SmartMail↔SmartMail / Gmail / QQ 7 条验收矩阵路径 |
| F-11 | 统一收件箱工作台 | 部分实现（单邮箱态） | Phase 1 补引导/筛选/徽标/发件选择；Phase 5 补分层同步与回复账户智能匹配 | P0 | F-02, F-03 | 一屏混看多账户邮件，来源清晰，可单账户筛选及跨账户分页搜索 |
| F-12 | AI Analysis Pipeline | 已实现（单源态） | 适配多来源同步触发、按 `(mailId, userId, accountId)` 去重与增量范围控制 | P1 | F-02, F-05/06 | 三类来源新邮件异步分析；关闭 AI 或 LLM 失败不影响基础邮件收发 |
| F-13 | AI 助手 & 工具路由 | 已实现（基础工具） | 增加 `list_accounts` 等契约、绑定态二次确认加固、Prompt Injection 隔离 | P1 | F-02, F-12 | 高风险操作须后端绑定确认；邮件正文作为不可信上下文隔离 |
| F-14 | 真实 RAG 检索 | 部分实现（Level 1） | 消除无提示 Mock 伪装，完善账户/发件人/日期条件与可跳转引用（可选 Level 2/3） | P0 | F-11 | 问答检索 100% 基于真实邮件，返回可验证引用 |
| F-15 | 公网部署 | 未实现（Phase 8） | Docker Compose / Nginx / Caddy HTTPS、OAuth 回调、生产环境变量 | P0 | F-04~F-10 | 外部网络通过 `https://<域名>` 正常访问并完成全业务闭环 |
| F-16 | 安全加固 | 部分实现 | 移除生产默认密钥、内网隔离 FastAPI/MySQL、速率限制、审计日志脱敏 | P0 | F-15 | 无默认密钥/测试后门、无 Open Relay、跨用户/跨账户越权全部拒绝 |
| F-17 | 数据库迁移管理 | 未实现（Phase 1 交付） | 引入 Flyway，合并 H2/MySQL 为 `V1__init_multi_account_schema.sql` | P0 | 无 | H2 与 MySQL 均能从零干净迁移并通过集成测试 |
| F-18 | 自动化测试覆盖 | 已建立三端基础 | 持续补齐多账户、OAuth/IMAP Mock、投递状态机与安全隔离测试 | P0 | 各 Phase | 每次变更后 `mvn test`、`pytest`、`vitest`、`vite build` 全绿 |

---

## D. Mail Server Architecture Decision（自有邮件服务器选型评估）

针对“SmartMail 自有域名邮箱（与 Gmail / QQ 真实互联网双向通信）”的目标，严禁从零手写生产级 SMTP Server，现有成熟方案横向比较如下：

| 评估维度 | **Stalwart Mail Server**（推荐轻量首选） | **docker-mailserver**（成熟容器标准） | **Mailcow** | **Mailu** | **自托管入站 + 第三方 SMTP Relay（混合推荐）** |
|---|---|---|---|---|---|
| 自有域名 / MX / TLS | 原生支持多域、ACME TLS、MTA-STS | 支持多域、Certbot/Traefik TLS | 完整支持 | 完整支持 | 域名完全自主；入站自托管、出站由 Relay 签名投递 |
| 入站 & 出站协议 | JMAP + IMAP4rev2 + SMTP/Submission + ManageSieve | Postfix (SMTP) + Dovecot (IMAP) + Rspamd | Postfix + Dovecot + Rspamd + SOGo | Postfix + Dovecot + Rspamd | 入站走自建轻量服务；出站走 **465/587 TLS API 或 SMTP Relay** |
| 账户管理 API | **原生 REST Admin API**（极易由 Spring Boot 自动建号） | 无 REST API（依赖 CLI `setup email add`，需轻量封装） | 完整 REST API（带 UI） | 提供 HTTP API | 取决于入站容器 + Relay API |
| 内存/资源占用 | **极低（Rust 单二进制/单容器 ~150–300MB RAM）** | 低–中（~500MB–1GB RAM，关闭 ClamAV 后） | **高（推荐 ≥4–6GB RAM，15+ 容器）** | 中（~1.5–2GB RAM） | **极低** |
| **云厂商 25 端口出站封禁** | 直发受 25 端口限制，但可配 Relay Outbound | 直发受 25 端口限制，支持配 Relay | 直发受 25 端口限制，支持配 Relay | 直发受 25 端口限制 | **彻底绕开出站 25 端口封禁与新 IP 信誉冷启动问题** |
| IP 信誉与进垃圾箱风险 | 依赖公网 IP 历史声誉与 PTR | 依赖公网 IP 历史声誉与 PTR | 依赖公网 IP 与 Rspamd 调优 | 依赖公网 IP | **极高送达率**（借助 Resend / AWS SES / SendGrid / 阿里云邮件推送高信誉池） |
| 运维与升级成本 | 低（单镜像、内置反垃圾与 DKIM/SPF/DMARC） | 中低（文档极全，纯文本/环境变量驱动） | 中高（组件众多） | 中 | 中（但排障最省心） |
| 成本 | 完全开源免费 | 完全开源免费 | 完全开源免费 | 完全开源免费 | 免费额度内 $0（如 Resend 3000 封/月免费，SES 按量极低） |

### 选型建议
1. **首选推荐方案**：**Stalwart Mail Server（或 docker-mailserver）** 作为独立容器化 Mail Server；如果后续核查发现你的云服务器**封禁 TCP 25 出站或不支持 PTR 反向解析**，立即叠加 **「自托管入站（收 25 端口）+ 第三方 SMTP Relay 出站（发信走 587/465 或 HTTPS API）」** 混合架构。
2. **备选方案（服务器资源 ≥4GB 且希望带可视化管理后台）**：**Mailcow**（仅当服务器内存充裕且确定 25 端口与 PTR 畅通时选用）。
3. **实施前硬门槛**：在正式部署前必须先验证云厂商 **25 端口入/出站连通性、PTR 权限、域名所有权与 DNS 后台可用性**；选定后再经你确认后执行安装。

---

## E. Migration Readiness Matrix（V1 → V2 迁移接口矩阵）

| ID | 当前 V1 模块 | V2 对应模块 | 迁移边界 | 当前 V1 改动策略 | 优先级 | 风险 |
|---|---|---|---|---|---|---|
| M-01 | `MailService` / 新建 `com.smartmail.provider` | `packages/providers` | Mail Provider Boundary | Phase 1 抽离 `MailProvider`、`ProviderCapabilities`、`MailProviderRegistry`、`SmartMailProvider` | **M0** | 接口过度抽象导致 Phase 2/3 返工（应对：严格保持接口精简） |
| M-02 | `SysUser` / 新建 `MailAccount` | `packages/core` & `storage` | Account Scope Boundary | Phase 1 解耦用户与邮箱账户，所有数据访问受 `account_id` + `user_id` 双重约束 | **M0** | 漏改历史查询条件导致跨账户串数据 |
| M-03 | `MailMessage` / `MailboxItem` | `packages/storage` (SQLite) | Provider Message Identity | Phase 1 增加 `provider_type`、`provider_message_id`、`provider_thread_id` 与去重索引 | **M0** | 误用 `Message-ID` 当全局主键导致冲突 |
| M-04 | `MailAccountService` sync 入口 | `packages/sync` | Mail Sync Engine Boundary | Phase 1 预留 `sync_cursor`、`sync_status` 与 `MailProvider.sync()`，Phase 2/3 落地增量引擎 | **M0** | 同步游标失效未恢复导致漏信/重信 |
| M-05 | `SmartMailProvider` / Mail Server | 可选 Server Provider | SmartMail Mail Server Boundary | Phase 1/4 将应用业务与 Mail Server 完全隔离，V2 可自由保留或移除 | **M0** | 应用层直接假设自有服务器存在 |
| M-06 | `CredentialCryptoService` | OS Secure Storage | Credential Boundary | Phase 1 独立凭据加解密与脱敏封装，严禁把解密逻辑写死在 Provider 内 | **M0** | 加密密钥泄漏或日志打印明文 Token |
| M-07 | `MailService.send` 投递结果 | `SendResult` 状态机 | Mail Delivery Boundary | Phase 1 引入 `delivery_status`，Phase 3/4 区分 `QUEUED`/`SUBMITTED`/`DELIVERED`/`BOUNCED` | **M0** | SMTP 网络超时盲目重试导致重复发信 |
| M-08 | Spring Controller → Service | Electron IPC / MCP / CLI → TS Core | Application Service Boundary | Controller 保持薄层参数校验与响应包装，业务留在 Service | **M1** | 业务规则散落在 Controller |
| M-09 | `frontend/src/api/client.ts` | Electron IPC Transport | Frontend Transport Boundary | Phase 1 抽出 `ApiTransport` / `HttpTransport` 契约，组件不直接依赖 Axios/URL | **M1** | 过度设计无用 IPC Mock（应只做最小 HTTP 适配） |
| M-10 | `InternalToolController` & `tool_router.py` | `apps/mcp` & TS Tool Registry | Agent Tool Contract | Phase 1 扩展 `list_accounts` 等内部工具与 `accountId` 参数，保持工具 Schema 独立 | **M1** | Agent 绕过服务直接查库或持明文密钥 |
| M-11 | `agent/app/llm/provider.py` | `packages/llm` | LLM Provider Boundary | 保持 `provider`/`model`/`fallbackReason` 结构化输出边界，不绑定具体框架 | **M1** | 上下文/流式事件契约前后不一致 |
| M-12 | `SearchService` & `rag_tool.py` | `packages/search` (SQLite FTS5) | Retrieval Boundary | 检索输入/输出/引用结构与 LLM 问答解耦，便于未来替换为 FTS5/向量 | **M1** | SQL 方言差异 |
| M-13 | MySQL + Flyway DDL / `AiAnalysisTask` | SQLite + Local Worker | Storage & Task Boundary | 通过 Flyway 记录完整演进；不在 V1 提前写 TS/Electron/SQLite 代码 | **M2/M3** | 提前过度工程化拖慢 V1 交付 |

---

## F. Action Backlog（可执行任务清单）

| Task ID | 目标 | Phase | 优先级 | 前置依赖 | 核心涉及文件 | 验收标准 & 测试方式 | 迁移收益 | 风险 | 工作量 |
|---|---|---|---|---|---|---|---|---|---|
| **P0-01** | 仓库审查与 V1 Action Plan 文档归档 | Phase 0 | P0 | 无 | `docs/planning/v1-action-plan.md` | 完整包含 A~J 10 部分并与真实源码/测试一致 | M2 全景规划 | 文档与代码脱节 | M |
| **P1-01** | 引入 Flyway，建立 H2/MySQL 统一 `V1` 多账户 Schema | Phase 1 | P0 | P0-01 | `backend/pom.xml`, `V1__init_multi_account_schema.sql`, `application*.yml` | H2 与 MySQL 干净迁移，旧重复建表删除；`FlywayMigrationAndAccountSchemaTest` 通过 | M0/M2 持久化基线 | H2 MySQL 模式方言差异 | M |
| **P1-02** | 实现 `com.smartmail.account` 多账户与凭据加密模块 | Phase 1 | P0 | P1-01 | `MailAccount*`, `CredentialCryptoService`, `MailAccountService`, `MailAccountController` | 注册 0 邮箱起步；开通自有邮箱、设默认、两段式解绑（只读/级联清理）单测全过 | M0 账户与凭据隔离 | 级联删除误删共享消息（需查孤立引用） | L |
| **P1-03** | 实现 `com.smartmail.provider` 与 `SmartMailProvider` | Phase 1 | P0 | P1-02 | `MailProvider`, `MailProviderRegistry`, `SmartMailProvider`, `GmailProviderStub`, `ImapSmtpProviderStub` | `MailService.send` 路由到 `SmartMailProvider`，多账户互发成功，Stub 返回 501 | M0 Provider 契约 | Stub 误用 Mock 返回假成功 | L |
| **P1-04** | 改造 Workspace / Search / InternalTool / `DemoDataInitializer` | Phase 1 | P0 | P1-02, P1-03 | `WorkspaceService`, `SearchService`, `MailboxItemMapper`, `InternalTool*`, `DemoDataInitializer` | 支持按 `accountId` 筛选、返回来源字段；`demo` 预置双邮箱；42+ 后端测试全绿 | M0/M1 | 打破旧 DTO/单测构造器兼容 | M |
| **P1-05** | 前端 `HttpTransport`、0 邮箱引导、设置账户管理与列表筛选 | Phase 1 | P0 | P1-02, P1-04 | `transport.ts`, `client.ts`, `mailStore.ts`, `MailboxOnboarding.vue`, `SettingsDialog.vue`, `Sidebar.vue`, `MailList.vue`, `ComposeDialog.vue`, `MailApp.vue` | 新用户可见三选一引导；`demo` 可切换双邮箱、选发件人、执行两段式解绑；Vitest + Build 通过 | M1 前端传输层 | 影响现有测试组件挂载 | L |
| **P2-01** | Google Cloud OAuth 2.0 授权绑定、刷新与解绑 | Phase 2 | P0 | P1-03 | `backend/.../provider/gmail/*`, `MailAccountController` | 真实浏览器授权回调成功，加密存 Refresh Token，过期自动刷新，解绑撤销 | M0 OAuth | OAuth 审核限制测试用户数量 | L |
| **P2-02** | Gmail API 读写/发信/附件 + History API 增量同步 | Phase 2 | P0 | P2-01 | `GmailProvider`, `GmailSyncService` | 真实 Gmail 收发、线程、Label、附件与远端状态同步验收通过 | M0 同步引擎 | API 限流与 `historyId` 过期重建 | XL |
| **P3-01** | 通用 `ImapSmtpProvider` + QQ 邮箱授权码接入与同步 | Phase 3 | P0 | P1-03 | `backend/.../provider/imap/*` | QQ 邮箱文件夹、`UIDVALIDITY` 增量同步、MIME 附件、SMTP 发信与 `Sent` 防重全过 | M0 通用协议 | 中文头编码、QQ 限频与重复 Sent | XL |
| **P4-01** | 验证域名/服务器 25 端口/PTR，选定并部署 Mail Server + DNS | Phase 4 | P0 | 外部资源 | `deploy/mailserver/*` | MX/SPF/DKIM/DMARC/TLS 就绪，无 Open Relay | M0 基础设施 | 25 端口封禁或域名备案阻塞 | L |
| **P4-02** | 对接 `SmartMailProvider` 与 Mail Server，跑通互联网 7 条验收路径 | Phase 4 | P0 | P4-01, P2-02, P3-01 | `SmartMailProvider`, 投递状态服务 | SmartMail↔Gmail/QQ 双向真实通信、退信识别、限流全过 | M0 | 垃圾箱投递率波动 | L |
| **P5-01** | AI Unified Inbox 完整体验与分层按需同步 | Phase 5 | P1 | P2-02, P3-01 | `WorkspaceService`, 分层同步器, 前端工作台 | 跨账户混排搜索、回复自动匹配原收件人、元数据优先+正文按需拉取 | M0/M1 | 大邮箱首次加载性能 | L |
| **P6-01** | AI 分析/Agent/简报全面覆盖多源真实邮件 + 安全防注入 | Phase 6 | P1 | P5-01 | `AnalysisService`, `AgentFacadeService`, `agent/app/services/*` | 三类真邮箱自动触发分析且不重跑 LLM；邮件正文隔离防注入；绑定式二次确认 | M1 Agent | 外部同步触发过量 LLM 费用 | L |
| **P7-01** | 强化真实检索（消除静默 Mock）并视工期推进 Level 2/3 RAG | Phase 7 | P0/P1 | P5-01 | `SearchService`, `rag_tool.py`, 可选索引服务 | 禁用生产 Mock 伪装，提供可点击跳转的真实邮件引用 | M1 检索 | Level 3 向量模型资源需求 | M–L |
| **P8-01** | 公网 Docker Compose + Nginx/Caddy HTTPS 部署与安全清零 | Phase 8 | P0 | P2~P7 | `docker-compose.yml`, Nginx/Caddyfile, 生产配置 | 移除默认密钥与演示账号、隔离内网端口、HTTPS 与备份恢复验证通过 | — | 配置疏漏导致密钥暴露 | L |
| **P9-01** | V1 全链路真机验收、文档更新与冻结 `v1.0.0-course` Tag | Phase 9 | P0 | P8-01 | `docs/report/*`, `RUNNING_GUIDE.md` | 7 条通信矩阵 + AI + 安全验收记录完整，等待确认后打 Tag | V1 冻结 | 真实网络偶发抖动 | M |
| **V2-01..06** | 课后 6 项 PoC（TS Gmail / SQLite FTS5 / Electron / TS Agent / MCP / 迁移） | Phase 10+ | V2 | P9-01 | 新 `next` 分支 | 验证无 Java/Python/MySQL/Docker 桌面独立运行与 MCP stdio | V2 产品化 | 多进程 SQLite 锁竞争 | XL |

---

## G. Dependency Graph & Milestones（依赖图与关键路径）

```mermaid
flowchart TD
    P0["Phase 0: 源码审查与规划 (P0-01)"] --> P1A["Phase 1A: Flyway V1 基线 (P1-01)"]
    P1A --> P1B["Phase 1B: MailAccount & 加密 (P1-02)"]
    P1B --> P1C["Phase 1C: MailProvider 抽象 (P1-03)"]
    P1C --> P1D["Phase 1D/E: 服务适配与前端闭环 (P1-04, P1-05)"]

    EXT_G["并行前置: Google Cloud & OAuth 配置"] --> P2["Phase 2: Gmail Provider (P2-01, P2-02)"]
    P1D --> P2
    P1D --> P3["Phase 3: QQ IMAP/SMTP Provider (P3-01)"]

    EXT_M["并行前置: 域名/云主机/25端口/PTR核查"] --> P4["Phase 4: Mail Server & 互联网互通 (P4-01, P4-02)"]
    P1C --> P4

    P2 --> P5["Phase 5: 统一收件箱与分层同步 (P5-01)"]
    P3 --> P5
    P4 --> P5

    P5 --> P6["Phase 6: AI/Agent多源适配与安全隔离 (P6-01)"]
    P5 --> P7["Phase 7: 真实 RAG 与引用 (P7-01)"]

    P6 --> P8["Phase 8: 公网 HTTPS 部署与安全验收 (P8-01)"]
    P7 --> P8
    P8 --> P9["Phase 9: 全链路验收 & v1.0.0-course (P9-01)"]
    P9 --> V2["Phase 10+: V2 Electron+TS+SQLite+MCP PoC"]
```

**关键路径提示**：除 `P1-01 → P1-03 → P2/P3 → P5 → P8` 主链外，**Google Cloud OAuth 配置** 与 **服务器 25 端口/PTR/域名核查** 是最容易卡死后期的外部阻塞点，必须在 Phase 1 结束后立即并行验证。

---

## H. Architecture Decision Records（ADR-001 ~ ADR-016）

- **ADR-001（课程交付与日常可用并行）**：[已确认] V1 既满足课程实训答辩，也面向真实日常收发与公网部署，禁止以 Mock 充数。
- **ADR-002（V1 保留 Vue + Spring Boot + FastAPI + MySQL）**：[已确认] 课程结束前不进行全栈语言迁移，控制交付风险。
- **ADR-003（Application User 与 Mail Account 分离，方式 B 对齐 `Mail-0/Zero`）**：[已确认] `sys_user` 保留 `email` 仅作应用登录标识；`mail_account` 管理 `0..N` 个外部/自有邮箱连接，`sys_user.default_account_id` 指向默认发件账户；注册不自动发邮箱，登录后支持三选一引导。
- **ADR-004（统一 `MailProvider` 抽象与 Capability Detection）**：[已确认] 通过接口 + 能力声明统一调度 `SmartMailProvider`、`GmailProvider`、`ImapSmtpProvider`，不掩盖服务商真实能力差异。
- **ADR-005（Gmail 优先，QQ 为第二 Provider）**：[已确认] Phase 2 先验证 OAuth + REST 模型，Phase 3 验证通用 IMAP/SMTP 模型。
- **ADR-006（自有域名邮箱支持互联网双向通信）**：[已确认] 合法自有域名配合完整 DNS（MX/SPF/DKIM/DMARC/PTR）实现与 Gmail/QQ 双向互通。
- **ADR-007（Mail Server 与 Application Core 分离）**：[已确认] Spring Boot 不承担底层 SMTP MTA 职责，保持独立边界便于 V2 决定去留。
- **ADR-008（复用成熟 Mail Server / 混合 Relay）**：[已确认/待选型确认] 优先评估 Stalwart / docker-mailserver（受 25 端口限制时叠加第三方 SMTP Relay）。
- **ADR-009（V2 技术栈锁定 TS + SQLite + Electron）**：[已确认] 课后落地 Local-first 桌面端，普通用户零服务器/Docker 依赖。
- **ADR-010（Frontend Transport Boundary）**：[已确认] Phase 1 引入 `ApiTransport` / `HttpTransport` 最小封装，未来通过替换为 `ElectronIpcTransport` 复用全部 Vue 3 UI。
- **ADR-011（统一 Agent Tool Contract）**：[已确认] Agent 仅通过结构化 Tool 接口访问邮件业务，为 V2 TypeScript Tool Registry 与 MCP Server 铺路。
- **ADR-012（默认不引入 Redis）**：[已确认] V1 使用 MySQL + 任务表 + Spring Scheduler + 内存缓存；V2 使用 SQLite + Local Worker，不增加多余中间件。
- **ADR-013（邮件安全、两段式解绑与服务端确认）**：[已确认] 凭据 AES-GCM 加密存储永不明文出库；解绑默认清除凭据保留历史只读并支持勾选 `purgeData=true` 彻底清缓存；高风险操作须绑定具体动作做服务端二次确认。
- **ADR-014（MCP 作为桌面客户端扩展能力）**：[已确认] V2 通过官方 TypeScript MCP SDK（stdio）对外暴露受控只读/确认写工具。
- **ADR-015（V2 自有邮件服务去留延期决策）**：[已确认延期] 课后结合用户需求、服务器运维成本与送达率决定保留、独立维护或停服。
- **ADR-016（V1→V2 迁移策略与 Flyway 单一 Schema）**：[已确认] Phase 1 清库重建并将多账户表结构固化为 Flyway `V1` 基线；Phase 2 起所有表变更严格走增量 Migration；V1→V2 具体替换方式待 Phase 10 PoC 后决定。

---

## I. Open Questions（待你确认的外部资源与条件）

在结束 Phase 1、正式投入 Phase 2–4（Gmail / QQ / Mail Server）前，请同步以下影响关键路径的外部信息：
1. **课程最终截止/答辩日期**，以及团队人数、分工与每周可投入时间；
2. **自有域名准备情况**：是否已购买合法域名？DNS 托管商是谁（阿里云/腾讯云/Cloudflare 等）？
3. **公网服务器条件**：云厂商、地区、内存/硬盘规格？**TCP 25 端口入/出站是否开放？是否支持配置 PTR 反向解析？大陆节点域名是否已做 ICP 备案？**
4. **Gmail OAuth 准备状态**：是否已有 Google Cloud Project 并准备好 Testing 模式测试白名单 Gmail 账号？
5. **QQ 邮箱测试号**：是否已有可用于测试的 QQ 邮箱并能开启 IMAP/SMTP 16 位授权码？
6. **RAG 深度要求**：课程是否硬性要求 Level 3 向量检索，还是 Level 1/2 真实检索即达标？

---

## J. Next Action（当前立即执行任务）

紧接着本规划文档之后，**立即在分支 `feature/v1-unified-inbox` 上执行 Phase 1**：
1. 启用 Flyway `V1__init_multi_account_schema.sql`，统一 H2 与 MySQL 基线；
2. 实现 `com.smartmail.account`（多账户 CRUD、加密凭据封装、自有邮箱一键开通、两段式解绑）与 `com.smartmail.provider`（`MailProvider`、`MailProviderRegistry`、`SmartMailProvider`、`GmailProviderStub`、`ImapSmtpProviderStub`）；
3. 改造 `MailService`、`WorkspaceService`、`SearchService`、`InternalToolService` 与 `DemoDataInitializer`（为 `demo` 预置双邮箱）；
4. 落地前端 `HttpTransport`、0 邮箱三选一引导页、设置页账户管理、侧边栏账户筛选与写信发件账户选择，并运行三端全量自动化测试验证闭环。
