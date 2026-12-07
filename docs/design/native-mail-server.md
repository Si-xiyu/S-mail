# 原生邮箱与 SMail Server 选型、对接与验收

本文记录原生邮箱基础设施的选型依据、SMail Core 与 SMail Server 的对接契约，以及本机可完成和仍需公网资源复验的范围。产品规则以 [CONTEXT.md](../../CONTEXT.md) 为准，工作包顺序见[开发计划](../../开发计划.md)。

## 1. 结论摘要

V1 采用**仓库内独立进程的 SMail Server**：由它直接管理原生邮箱地址、邮件存储和公网 SMTP 收发；Spring Boot Core 通过受限网络内的 HTTP 内部接口调用。选择它而不是托管邮箱 API，原因是 V1 对生命周期有精确要求：

- 创建与永久删除必须可程序化完成；
- 删除完成后，未知地址必须在 SMTP `RCPT TO` 阶段返回 `550 5.1.1 User unknown`；
- 删除必须清除邮件与附件，并能安全重试；
- 同地址重建必须得到新的内部 ID 和空邮箱；
- 发信提交与实际送达需要分成两个可观察状态。

托管邮箱服务通常能解决送达率和运维问题，但地址开通/删除的 API、计费模型和按地址拒收行为不完全受本项目控制。自建 SMTP 收件边界可以直接实现上述语义，并把邮件数据留在本项目存储中。生产环境的**出站**建议接入成熟中继（Amazon SES、SendGrid、Mailgun 等）以改善送达率；**入站**仍由 SMail Server 的 25 端口接收，或由部署方在 Server 前放置 Postfix/HAProxy 做 TLS 与反垃圾。

## 2. 候选方案核对

| 方案 | 程序化开户/删除 | 收件地址级拒收 | 邮件存储/读取 | 出站送达 | 判断 |
| --- | --- | --- | --- | --- | --- |
| 仓库内 SMail Server（本方案） | 自有 HTTP API，直接控制 | 自有 SMTP 在 RCPT 阶段拒绝 | 自有 H2/MySQL + 文件存储 | 直连 MX 或配置 Relay | **V1 采用**。语义最可控，能在本机用协议测试验证。 |
| Mailcow / Postfix + Dovecot | Mailcow API 可增删邮箱，Postfix 对未知收件人返回 550 | 成熟 | IMAP/Web 管理，需再接一层 | 成熟，需运维反垃圾/TLS/PTR | 生产备选。若运维团队已有邮件平台，可用薄适配层替换 Server 内部实现。 |
| AWS WorkMail | WorkMail API + Directory Service 可创建/删除用户 | 由服务端处理，错误码需实测 | 有 IMAP/EWS/SMTP | 成熟 | 成本与目录依赖重；删除后的地址复用/旧 ID 语义受服务端影响，需额外映射。 |
| Google Workspace / Microsoft 365 | Admin SDK/Graph 可创建/删除用户 | 由服务端处理 | 有 Gmail/Graph API | 成熟 | 适合真实用户邮箱，不适合按 Agent 高频创建删除；成本高。 |
| Zoho Mail | 管理 API 可创建用户/邮箱，能力随套餐变化 | 由服务端处理 | 有 IMAP/API | 成熟 | 可做托管候选，需采购并核对 API 限额。 |
| Amazon SES / SendGrid / Mailgun | 只负责发信或入站路由，不提供完整邮箱生命周期 | 不适用 | 不适用 | 强 | 作为**出站 Relay**或入站 webhook 补充，不单独承担原生邮箱。 |
| Cloudflare Email Routing | 只做入站转发，不存储、不提供发信 | 不适用 | 不适用 | 不适用 | 不能作为原生邮箱存储。 |

### 选择依据

1. **语义可控**：删除后地址从本地 `native_mailbox_claim` 移除，SMTP `RCPT TO` 查不到活动邮箱即拒绝，能稳定复现 `550 5.1.1`。
2. **可验证**：同一进程内可以启动 HTTP 和 SMTP，自动化测试能覆盖创建、收信、删除、重建和旧 ID 失效，不依赖外部账号。
3. **可迁移**：Core 只依赖 HTTP 契约。后续若改用 Mailcow/WorkMail，保留同一契约，替换 Server 内部实现即可。
4. **风险隔离**：SMTP 端口、存储和邮件解析是独立进程，故障不会拖垮 Core 的用户、Key、审批和审计。

### 已知代价

- 需要运维公网 IP、25 端口、PTR、TLS、SPF/DKIM/DMARC、反垃圾与滥用处理。
- 直连 MX 的送达率通常低于专业 Relay；生产建议 `SMARTMAIL_NATIVE_DELIVERY_MODE=relay`。
- 本实现只覆盖 V1 所需的 SMTP 子集，不实现 IMAP/POP3 客户端访问；用户和 Agent 统一经 Core 读取。

## 3. 需要用户/运维提供的资源

| 资源 | 用途 | 验收前必须 |
| --- | --- | --- |
| 项目域名，例如 `smail.example` | 原生邮箱后缀 | 是 |
| DNS 管理权限 | MX、SPF、DKIM、DMARC、可选 PTR 反向解析 | 是 |
| 公网服务器/静态 IP | 运行 Server，监听入站 25 | 是 |
| 入站 TCP 25 放行 | 接收 Gmail/QQ 投递 | 是 |
| 出站 TCP 25 或 587/465 | 直连 MX 或连接 Relay | 是 |
| TLS 证书 | 25 端口 STARTTLS/前端 MTA | 建议 |
| Relay 账号（SES/SendGrid/Mailgun 等） | 生产出站 | 建议 |
| 已明确授权的 Gmail 测试账号 | 双向互投验收 | 是 |
| 已明确授权的 QQ 邮箱测试账号及授权码/收件地址 | 双向互投验收 | 是 |

### DNS 最小配置示例

以下以 `smail.example`、入站主机 `mx.smail.example`、出站 Relay 为 SES 为例；实际值以部署方为准。

```dns
; 入站
smail.example.            MX    10 mx.smail.example.
mx.smail.example.         A     203.0.113.10
; 可选：IPv6 AAAA

; SPF：只允许本机与 Relay 代表域名发信
smail.example.            TXT   "v=spf1 a:mx.smail.example include:amazonses.com -all"

; DKIM：由 Relay 或前置 MTA 生成，按服务商给出的 selector 填写
smail._domainkey.example. TXT   "v=DKIM1; k=rsa; p=..."

; DMARC
_dmarc.smail.example.     TXT   "v=DMARC1; p=quarantine; rua=mailto:dmarc@smail.example"
```

PTR 由 IP 所属云商配置为 `mx.smail.example`。若使用 Relay，按 Relay 要求验证发信域并添加其 DKIM/SPF 记录。

## 4. 本机已实现与实测范围

本机（macOS，JDK 21/Maven，无公网域名与 25 端口）完成了：

- Server 独立进程、内部 HTTP API 和共享令牌认证；
- 原生邮箱创建、按地址查询、重复创建冲突、完整地址确认删除、删除重试、同地址重建；
- 入站 SMTP 协议、`RCPT TO` 阶段 `550 5.1.1 User unknown`、邮件与附件落盘/读取；
- 可选 STARTTLS（PKCS12 密钥库）；
- 发信提交、Relay/直连 MX 投递、提交状态与送达状态分离；
- 按 envelope 收件人记录投递结果和独立重试次数，支持 `PARTIAL`，已送达收件人不会因其他收件人失败而重复发送；
- 入站多收件人在同一事务写入，任一收件人删除则整封回滚并返回 `451`；入站原文添加 `Received`/`Return-Path`；
- 旧内部 ID 在删除/重建后的读取、删除和消息请求失效；
- 自动化测试 22 项全部通过，命令和结果见 [Server README](../../server/README.md) 与[统一收件箱验收记录](./unified-inbox.md#原生邮箱-server本轮)。

**未完成的外测**（因当前环境无域名、DNS 权限、公网 25 端口和授权测试账号）：

- Gmail → SMail、SMail → Gmail 的真实公网投递与回复；
- QQ → SMail、SMail → QQ 的真实公网投递与回复；
- 真实 DNS 下的 MX 解析、SPF/DKIM/DMARC 通过、PTR 与 TLS；
- 云商对 25 端口的出站限制和 Relay 账号的实际配额。

## 5. 外测复验步骤

1. 在目标域名配置 MX、A/AAAA、SPF、DKIM、DMARC 和 PTR，等待 DNS 生效。
2. 在公网主机启动 Server：`SMARTMAIL_NATIVE_MAIL_DOMAIN=smail.example`，SMTP 监听 `25`，配置 TLS 或前置 MTA，配置 Relay（推荐）。
3. 从 Gmail/QQ 向 `review@smail.example` 发信，确认 SMTP 日志出现 `250 2.0.0 Ok`，并通过 Core/Server API 读到原文和附件。
4. 从 Server API 向授权 Gmail/QQ 地址提交发信，轮询 submission 状态到 `DELIVERED`；在对端实际收件箱确认主题、正文、附件和发件人。
5. 从 Gmail/QQ 回复，确认回信进入同一个原生邮箱。
6. 删除 `review@smail.example`，用 `swaks --to review@smail.example --server mx.smail.example:25` 或 `telnet` 确认 `RCPT TO` 返回 `550 5.1.1 User unknown`。
7. 重新创建同地址，重复步骤 3–5，确认新内部 ID、空邮箱、旧 ID 请求返回 `410`。
8. 将每次外测的 Git 提交、时间、脱敏地址、SMTP 响应和收件方截图/邮件头补入[统一收件箱验收记录](./unified-inbox.md)。

## 6. Core 与 Server 的职责边界

| 事项 | Core | SMail Server |
| --- | --- | --- |
| 用户、登录、邮箱归属 | 负责 | 不感知 |
| API Key、权限、审批、审计 | 负责 | 不感知；只校验内部令牌 |
| 地址分配与冲突 | 转交用户请求 | 负责；活动地址唯一 |
| 邮箱创建/读取/删除 | 通过内部 API 调用 | 负责并返回稳定内部 ID |
| 删除后的 Key/审批处理 | 在删除开始前关闭授权，成功后才标记完成 | 只负责地址、邮件、附件和存储清理 |
| 入站 SMTP | 不参与 | 负责 RCPT 校验、收信和落盘 |
| 发信提交 | 审批通过后提交 | 接收并异步投递 |
| 实际送达 | 展示 Server 状态 | 负责 Relay/MX 投递并记录结果 |

删除与发送的详细时序、重试和失效规则见 [Core 对接契约](./native-mail-core-contract.md)。

## 7. 阶段与提交边界

- 阶段一：基础设施评估、契约与资源清单（本文及对接文档）。
- 阶段二：Server 骨架、数据库、创建/查询/删除/重建与测试。
- 阶段三：入站 SMTP、邮件/附件存储与拒收测试。
- 阶段四：发信提交、Relay/直连 MX 投递与状态查询。
- 阶段五：运行文档、Core 示例与真实验收证据回填。
