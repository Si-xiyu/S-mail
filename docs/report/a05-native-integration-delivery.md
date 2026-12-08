# A05 原生邮箱集成交付记录

本文记录 A05.1（Core→Server 原生接口）、A05.3 Core 侧永久删除、A05.4 同地址重建和 A06.1–A06.3 的实现、提交、测试、真实联调与缺口。产品规则见 [CONTEXT.md](../../CONTEXT.md)，接口见[原生邮箱 Core 集成契约](../design/native-mailbox-core-integration.md)，Server 契约见 [Core 对接契约](../design/native-mail-core-contract.md)。

## 分支与提交

- 工作分支：`feature/v1-native-integration`
  - `73b568e` 建立契约与 Server HTTP 客户端
  - `845ebb6` 按第一轮审查加固状态校验与重试语义
  - `0fae508` 原生邮箱创建/同步/发信/完整地址删除
  - `15e3358` 真实 Server 回环联调、部署与 E2E 脚本
  - `32af046` 按第二轮审查修复迁移、删除并发、同步回填与发信幂等
- 集成分支：`integration/v1-native`
  - `03844fc` 合入已验收 `dev/server`
  - `7220e0d` 合入 `feature/v1-mail-providers`（A01.3）
  - `d629c3b` 合入 `feature/v1-core-keys`（A03）
  - `96a340c` 合入 `feature/v1-send-approval`（A04）
  - `00ac649` 合入 `feature/v1-mail-workspace`（A05.2）
  - 集成分支追加 A03/A04 适配器、审批过滤器、统一迁移编号和联合验收证据。

## 接口与身份

- Core 邮箱 ID 统一为 `mail_account.id`；原生邮箱额外保存 `native_mailbox.id`（同值）、`server_mailbox_id`（Server UUID）、`server_generation`。
- 工作台/Agent/Key/审批均使用 `accountId`；Server UUID 只在 Core→Server 内部使用。
- 对外 REST：`POST/GET /api/v1/native-mailboxes`、`GET /{id}`、`DELETE /{id}`（完整地址确认）、`POST /{id}/sync`、`GET /{id}/messages/{mailId}/delivery`；读取正文/附件/发信沿用 `/mails`、`/attachments`、`/mailboxes`。
- Agent Key：A03 的 `ACCOUNT/{accountId}` 同时覆盖已连接邮箱和原生邮箱；A04 审批执行前按 Key ID 重查。
- 删除钩子：`MailboxAuthorityHook.close(accountId,userId)`；集成分支中 A03/A04 适配器 `@Order(0)`，JDBC 兜底 `@Order(100)`。

## 迁移

新装使用 `backend/src/main/resources/db/mysql/01_schema.sql`。旧库按顺序执行：

1. `03_mail_accounts.sql`
2. `04_agent_send_approval.sql`
3. `05_provider_connections.sql`
4. `06_agent_keys.sql`
5. `07_native_mail.sql`
6. `08_provider_body_retry.sql`
7. `09_native_address_width.sql`

`07` 新增 `native_mailbox`、`native_submission`，并对已有库把 `mail_account.email` 从 128 放宽到 190（与 Server 地址上限对齐）；不触碰邮件、映射和附件内容。已有旧库升级后保留原邮箱连接、`enc:v1:` 凭据、邮件、条目、Provider 映射和附件记录，07 可对早期版本重复执行补齐列和唯一索引。

## 测试结果

| 范围 | 命令 | 结果 |
| --- | --- | --- |
| Core | `cd backend && mvn -q test` | 188 项通过，0 failure，0 error |
| Server | `cd server && mvn -q test` | 29 项通过，0 failure，0 error |
| 前端单测 | `cd frontend && npm test` | 54 项通过 |
| 前端构建 | `npm run build` | 通过 |
| 浏览器替身 | `npm run test:e2e` | 13 项通过 |

原生专项：`NativeServerClientTest` 7 项、`NativeMailboxLifecycleTest` 12 项。

## 真实 Server + MySQL 联合验收

环境：macOS、JDK 21、MySQL 8、真实 `server/` 进程（HTTP 8090、SMTP 2525、Relay 到本机 sink 2526）、Core（8080，MySQL profile）、本地 Agent。地址脱敏为 `final5-224804@smail.local`。

- 同一原生邮箱三把 Key：只读禁止发信、逐封审批、直接发信。
- Agent 读取 200；禁止发信 403；审批提交 202 → 工作台批准 → `SUBMITTED` → Core 投递 `DELIVERED`；直发 `DELIVERED`。
- 撤销只读 Key 后读取 401，其余 Key 仍可用。
- 错误地址删除 400；正确删除 `revokedKeyCount=2`、`cancelledApprovalCount=1`、`purgedMailCount=3`；Server 旧 ID 410；待审批 CANCELLED；旧 Key 401；SMTP `550 5.1.1 User unknown`。
- 同址重建新 Core ID 7、generation 2；旧 ID 410；新 Key 读取新邮件 200。
- Core 重启后邮箱、旧 ID 410、收件箱和 Key 状态保持。
- MySQL 另用旧 `01_schema.sql` + `07` 完成升级库上的创建→入站→同步→删除→重建→发信。

脚本：`scripts/e2e/native_e2e.py`、`scripts/e2e/native_key_approval_e2e.py`。

## 缺口

- 真实 Gmail、QQ 和第二套 IMAP/SMTP 服务器未提供，相关真实收发未执行。
- 项目域名、DNS、公网 25 端口、PTR、SPF/DKIM/DMARC 和真实 SMTP `550` 未验证；本机 `550` 与 Relay sink 不能替代公网结果。
- 真实 LLM 质量/自动归档规则未验证；分类自动化使用 Agent 规则回退。
- 工作台 UI 与真实后端的 Key/审批/原生邮箱链路未做真实浏览器联调；浏览器证据使用契约替身。

## 独立审查轮次

| 轮次 | 覆盖提交 | 发现与处理 | 复测 |
| --- | --- | --- | --- |
| 第 1 轮 | `73b568e`（客户端与契约） | 有效发现：409 `MAILBOX_DELETING` 被误判不可重试、未校验 201/202/200、未捕获全部 RestClient 异常、404 未校验 code、替身未覆盖 409/完整发信字段、文档迁移编号与真实 A03/A04 表冲突。修复见 `845ebb6`。 | 客户端 6 项、后端全量通过 |
| 第 2 轮 | `845ebb6..32af046`（生命周期、删除、重建、同步发信） | BLOCKER：`07` 缺 `purged_mails`；MAJOR：删除重试跳过 hide/cancel、同步分页提前退出、幂等键不重用、410/413 被包成 400、创建 409 跨用户接管、删除与同步并发残留、清理无证据。修复见 `32af046`；补删除逐表断言、跨页回填、响应丢失、跨用户冲突测试。 | 后端 63 项通过 |
| 第 3 轮 | `eea3ca7`（集成分支） | BLOCKER：A03 过滤器打断内置 Agent、内部令牌默认值、集成分支落后各工作包 tip；MAJOR：A03 目录未按 DELETING 失败关闭、创建/删除状态回写竞争、并发/客户端重试幂等、20–25 MiB 附件同步、审批附件清理不可重跑、旧 E2E 脚本不可运行。已合入 A01/A03/A04/A05.2 tip，修复目录过滤、条件状态更新、发信串行与附件上限、审批附件重清理、E2E 路径与迁移；内置 Agent/内部令牌修复由 A03 tip 带入。 | 后端 188、Server 29、前端 54、浏览器 13 项通过；真实 Server + MySQL 多 Key 联合验收通过 |

| 第 4 轮 | `7befdaa`（最终复核） | 无 BLOCKER；MAJOR：`01_schema.sql` 未同步 07 的原生唯一索引、07 对 `mail_account.email` 的放宽未在文档披露、客户端成功响应丢失后重试的重复发信风险未记录；MINOR：H2 `mail_account.email` 列宽未同步、内部 token 缺头返回 500、Key 自检文档路径过期。修复见 `af66c38`。 | 后端 188、Server 29、前端 54 项通过；复核结论“修正后可交付” |

审查环境与限制：Codex 通过 DSH subagent 只读运行；第 3 轮未启动真实 MySQL/Server/Gmail/QQ，真实联调由主代理在修复后执行。最终残余缺口见上节。


## 验收分支复测

`integration/v1-acceptance` 基于 `integration/v1-native`，合入 Server 的最终 SMTP 与投递修复。总验收使用一次 Codex 独立审查，修复了并发开户误删、删除期间可能新建 Key 或审批记录，以及长原生邮箱地址的字段长度不一致。

- Core 189 项，Server 29 项，Python Agent 45 项，前端 54 项，均通过。前端生产构建、浏览器契约替身的 13 项断言通过。
- 用真实 Core、Server、MySQL 和本机 SMTP sink 分别运行两个回环脚本。普通域名和超过 128 字符的邮箱地址均完成了入站、附件读取、直发与人工审批、撤销、删除后的 SMTP 550 和同地址重建。MySQL 版本为本机 Homebrew 26.10.0，Server 使用文件型 H2。
- 在临时 MySQL 库上从应用 09 前的结构执行 `09_native_address_width.sql`，核对五个相关字段均放宽到 190。
- 真实 Gmail、QQ、另一个 IMAP/SMTP 服务与项目域名公网互投仍需部署环境验收。运行入口见 [运行指南](../../RUNNING_GUIDE.md) 和[本机联调脚本说明](../../scripts/e2e/README.md)。


### 工作台与真实后端验收

在 `integration/v1-acceptance` 的 `4c50b5d` 上使用 Chromium，经 Vite 代理连接真实 Core。Core 使用独立的本机 MySQL 测试库，Server 使用文件型 H2，出站投递到本机 SMTP sink。

- 通过真实登录打开工作台，检查第三方邮箱配置入口，在未绑定第三方账号时创建原生邮箱。
- 通过真实 SMTP 投递邮件，经 Core 同步后，在浏览器打开正文并下载附件，核对附件字节。
- 在工作台签发只读、逐封审批和直接发送三类 Key。只读 Key 发信返回 403。逐封审批和直接发送分别在本机 sink 收到一封信。
- 在工作台单独撤销 Key，核对旧 Key 返回 401，其余 Key 仍可用。错误删除地址被界面拦截，正确删除撤销剩余两把 Key 并取消一条待审批。旧地址在 SMTP 返回 550，重建得到新 ID，旧 ID 返回 410。
- 验收过程未观察到未捕获的页面异常或 API 5xx。真实 Gmail、QQ 授权及公网投递仍需在部署环境验收。
