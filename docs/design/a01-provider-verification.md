# A01 第三方邮箱联调与验收记录

本页记录 A01.1–A01.3 的实现、自动化证据和真实账号联调状态。产品范围见 [CONTEXT.md](../../CONTEXT.md)，接口契约见 [第三方邮箱 Provider 契约](../api/mail-provider-contract.md)。最后更新：2026-12-07。

## 范围与环境

| 项 | 值 |
| --- | --- |
| 工作包 | A01.1 Gmail API + OAuth、A01.2 QQ IMAPS/SMTPS、A01.3 可配置 IMAP/SMTP |
| 分支 | `feature/v1-mail-providers` |
| 提交 | `63b804d` 首个可审查阶段；`27b2b79` 首轮审查修复；`ccd8341` 自审边界修复 |
| 基线 | `origin/dev/main@29a481d` |
| 构建 | JDK 21.0.9、Maven、Spring Boot 3.3.5、Angus Mail 2.0.3 |
| 本地数据 | H2 `MODE=MySQL`，测试库按类隔离 |
| 真实账号 | **未提供** Gmail OAuth 客户端、QQ 授权码或第二套 IMAP/SMTP 服务器 |

## 自动化证据

在 `backend/` 执行 `mvn -q test`，当前分支全量结果：

```text
tests=78 failures=0 errors=0 skipped=0
```

A01 相关测试覆盖：

| 测试类 | 覆盖点 |
| --- | --- |
| `GmailProviderContractTest` | Gmail history 首次/增量、history 过期回退、正文 raw、缓存键去重、删除事件 |
| `ProviderWorkflowTest` | Gmail OAuth 会话与回调、账号隔离、附件、已读远端更新、回复身份、发信、断开撤销 |
| `AccountProviderApiTest` | 连接测试不落库、自定义绑定、旧 QQ 载荷、列表不返回凭据、同步、游标重置、断开、上游切换隔离 |
| `ImapSmtpPresetTest` | QQ/Project/Custom 预设、TLS 归一化、旧行兼容、端口与域名校验 |
| `JakartaImapSmtpConnectionFactoryTest` | SSL/STARTTLS/NONE 的 Jakarta Mail 属性 |
| `ProviderHostPolicyTest` | 回环、私网、链路本地、CGNAT、IPv6 ULA、允许列表与项目邮箱例外 |
| `ImapSmtpProviderSyncTest` | UIDVALIDITY 分代、重复同步、历史回填分页、UID 查询失败停游标、元数据失败保留缓存、正文流失败重试标记、SMTP QUIT 失败、SMTP AUTH 检查 |
| `ProviderFailureWorkflowTest` | MIME 解析失败占位、后续同步补全、重复同步幂等、正文流失败保留条目 |
| `MimeContentTest` | 正常 MIME 与损坏 multipart 的解析边界 |

`mvn -DskipTests package` 本次未完成：Maven Central 返回 403，且本地未缓存 `maven-jar-plugin:3.4.2` 及其传递依赖。`mvn test` 已完成编译、测试编译和 78 项测试执行，因此记录为构建环境限制，不记为代码失败。

这些测试证明本地业务链路、协议参数、游标和错误分流；**不证明**真实 Gmail/QQ/第三方服务器可达、授权码有效、真实收件方收到邮件或 Google 端撤销生效。

## 真实账号联调清单

每次执行记录提交、日期、脱敏账号/域名、操作、HTTP 结果和收件方实际结果。凭据只通过环境变量或受限配置传入，不写入仓库、日志或截图。

### A01.1 Gmail

状态：**待执行（缺少测试账号与 Google Cloud OAuth 客户端）**。

1. 在 Google Cloud 启用 Gmail API，配置 OAuth 同意屏幕、测试用户和 Web 客户端；回调登记为 `http://127.0.0.1:5173/api/v1/mail-accounts/gmail/callback`。
2. 配置 `SMARTMAIL_GMAIL_CLIENT_ID`、`SMARTMAIL_GMAIL_CLIENT_SECRET`、`SMARTMAIL_GMAIL_CALLBACK`，从同一地址打开工作台。
3. 调用 `POST /api/v1/mail-accounts/gmail/authorize`，完成授权，确认 `GET /mail-accounts` 出现 `GMAIL` 行且 `connected=true`。
4. 首次同步后发送一封带中文正文和附件的邮件到授权测试地址；检查 `POST /mails` 的 `delivery.submitted` 与收件方实际收到。
5. 再制造一封远端新邮件，调用同步确认增量导入；检查已读/星标远端更新。
6. 调用 `DELETE /mail-accounts/{id}`，确认本地凭据清除、后续同步返回 400，并在 Google 账户中确认应用授权已撤销或按提示手动移除。

### A01.2 QQ

状态：**待执行（缺少 QQ 测试账号与授权码）**。

1. 在 QQ 邮箱设置中开通 IMAP/SMTP 并生成授权码。
2. 使用 `{"provider":"QQ","email":"<测试账号>","secret":"<授权码>"}` 绑定，确认连接测试通过。
3. 首次同步、第二封新信增量同步、中文正文、附件下载。
4. 通过 SMTP 发送到 Gmail/项目邮箱，以收件方实际收到为准。
5. 重复同步确认不重复导入；断开后确认后续同步返回 400，远端邮箱不再被 SMail 操作。

### A01.3 通用 IMAP/SMTP

状态：**待执行（缺少第二套服务器）**。

1. 准备与 QQ 不同的 IMAP/SMTP 服务器，记录主机、端口和 TLS 方式；内网服务器需配置 `SMARTMAIL_PROVIDER_ALLOWED_HOSTS`。
2. 先调用 `POST /mail-accounts/test`，确认 `imapOk`/`smtpOk` 和文件夹发现结果。
3. 用 `provider=CUSTOM` 绑定，完成首次/增量同步、附件、发信、断开。
4. 记录与 QQ 预设并存的账号列表，确认来源筛选、回复账号选择和分页未回归。

可直接使用 [`provider-live-check.sh`](../../backend/scripts/provider-live-check.sh) 执行 test/bind/list/sync/send/disconnect，脚本不打印授权码。

## 已完成的协议与数据验证

- **TLS 属性**：SSL 走 `imaps`/`smtps` 并校验服务器身份；STARTTLS 在明文端口强制升级；`NONE` 仅用于显式配置。
- **主机策略**：CUSTOM 主机在每次连接前解析并拒绝回环、私网、链路本地、CGNAT、IPv6 ULA；`PROJECT` 使用部署配置；允许列表供受控内网使用。
- **凭据**：`credential` 仍由 `ApiKeyCryptoService` 加密；测试与列表 DTO 不包含 secret；回归测试断言数据库值以 `enc:v1:` 开头且不含明文。
- **游标**：IMAP 游标包含文件夹路径与 UIDVALIDITY；历史回填每轮推进 10 封；正向 UID 查询失败时停止推进；上游切换清空游标并隔离消息身份。
- **失败邮件**：正文流失败或 MIME 解析失败先创建可见占位条目且不写远端链接，后续同步重新抓取并补全；正文过大等确定性限制保留占位并写链接。
- **迁移**：在本地 MySQL 26.10.0（Homebrew）的两个临时库验证：新库执行 `01_schema.sql` 后重复执行两次 `04_provider_connections.sql` 成功；模拟旧库执行 `03_mail_accounts.sql` 后得到全部 7 个连接列和 `mail_provider_message` 表。测试库已删除，未改动现有 `smartmail` 库。H2 建表路径也由测试覆盖。

## 缺口与风险

| 缺口 | 影响 | 下一步 |
| --- | --- | --- |
| 无真实 Gmail 授权 | 不能证明 OAuth、history、附件、发信和撤销在 Google 端生效 | 提供测试账号和 OAuth 客户端后按 A01.1 清单执行 |
| 无真实 QQ 授权码 | 不能证明 QQ IMAPS/SMTPS 实际收发 | 提供 QQ 测试账号后按 A01.2 清单执行 |
| 无第二套服务器 | 不能证明通用连接在非 QQ 服务器上可用 | 提供服务器后按 A01.3 清单执行 |
| MySQL 迁移仅在临时库验证 | 尚未在真实存量数据副本上启动新版本做端到端回归 | 备份目标库后执行 03/04，启动新版本核对账号、邮件和附件 |
| DNS 重绑定窗口 | 主机策略在解析时校验，连接仍按主机名进行 | 受控部署可固定 DNS；后续可改为连接已校验 IP |
| 永久损坏 MIME | 每次同步会重试抓取，产生额外 IMAP 读取 | 观察真实频率后可增加重试上限/人工忽略 |

## 代码审查记录

### 第 1 轮

- 覆盖提交：`63b804d`（A01 后端首个可审查阶段）。
- 审查方式：DSH `subagent` 调用本机 Codex CLI，保留默认 Codex 配置；`codex exec review --commit 63b804d`。Codex 退出码 0，25 个 Provider 测试通过。
- 发现：4 个 P1（自填主机 SSRF、历史回填跳过旧 UID、上游切换复用消息身份、升级文档缺少 04 迁移）、5 个 P2（正文失败不重试、正向游标越过失败 UID、SMTP QUIT 失败误报、无 AUTH 仍判成功、缓存刷新失败重置标志）。
- 处理：全部修复于 `27b2b79`；新增主机策略、来源隔离、回填分页、正向游标停止、占位补全、SMTP 关闭容错与 AUTH 检查测试。
- 复测：`27b2b79` 全量 77 项测试通过。

### 第 2 轮

- 覆盖提交：`27b2b79`（第 1 轮修复）。
- 审查方式：DSH `subagent` 调用本机 Codex CLI，保留默认配置。首选 `codex exec -C ... -s read-only` 和回退 `codex exec review --commit 27b2b79` 均在审查中途触发 Codex 账户用量上限（`You've hit your usage limit`），退出码 1，输出文件 0 字节；Codex 已阅读主机策略、同步、发信和迁移代码，但没有产出审查结论。
- 处理：未收到本轮 Codex 发现；本轮修复由主导 Agent 按第 1 轮问题和测试结果完成。
- 自审补强：发现并修复远端删除事件 `receivedAt=null` 的空指针风险（`ccd8341`），补上删除回归；消息补全失败保留重试标记；主机策略补充 IPv4-mapped IPv6 私网判断。
- 复测：`ccd8341` 全量 78 项测试通过，`mvn -DskipTests package` 通过；MySQL 迁移临时库验证通过。
- 缺口：Codex 用量恢复后应重跑第 2 轮，重点复核主机策略、身份隔离、正文重试和 SMTP 认证逻辑。第 2 轮未获得独立审查结论，不把它算作已通过。

### 最终交付审查尝试

- 覆盖提交：`15cb915`（文档与交接提交；代码提交到 `ccd8341`）。
- 审查方式：DSH `subagent` 调用本机 Codex CLI，保留默认配置，执行 `codex exec review --commit 15cb915`。
- 结果：退出码 1，输出文件 0 字节；Codex 在会话启动/路由阶段重试 5 次后再次报 `You've hit your usage limit`，提示最早 `Dec 8th, 2026 2:21 AM` 重试。未执行任何 diff 审查。
- 结论：最终交付未获得 Codex 独立审查结论，不标记为审查通过。工作树和提交未被该次调用修改。
- 本地兜底证据：代码提交 `ccd8341` 全量 78 项后端测试通过；`git diff --check` 通过；MySQL 迁移临时库验证通过；live-check 脚本语法与 help 输出通过。
