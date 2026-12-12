# SMail Server

SMail Server 是原生邮箱的独立进程：负责项目域名下的地址分配、开通、永久删除、邮件/附件存储、公网 SMTP 收信和发信提交。Core 通过受限网络内的 HTTP 内部接口调用，用户和 Agent 不直接访问本服务。

- 选型、DNS、资源清单与外测缺口：[原生邮箱与 SMail Server 选型](../docs/design/native-mail-server.md)
- Core 调用认证、错误码、删除时序和重试规则：[Core 对接契约](../docs/design/native-mail-core-contract.md)
- 本轮测试与验收证据：[统一收件箱验收记录](../docs/design/unified-inbox.md#原生邮箱-server本轮)

## 1. 组件与职责

| 组件 | 职责 |
| --- | --- |
| HTTP 内部 API | 创建/查询/删除邮箱，列邮件、读全文、下载附件，提交发信，查询投递状态 |
| 入站 SMTP | 在 `RCPT TO` 校验活动地址；未知/已删除地址返回 `550 5.1.1 User unknown`；收信落盘 |
| 存储 | 原始 `.eml`、解析正文、附件按 mailbox/内部 ID 分目录保存 |
| 投递 Worker | 读取 `QUEUED` submission，通过 Relay 或直连 MX 投递，记录 `DELIVERED`/`FAILED` |
| H2/MySQL | 邮箱 claim、邮件元数据、附件元数据、submission 状态 |

地址占用由 `native_mailbox_claim` 表唯一约束保证。删除只按内部 ID 定位，先删 claim，再清理数据和目录；同地址重建得到新 ID。详见契约文档。

## 2. 本地运行

需要 JDK 17+ 和 Maven。默认 HTTP `8090`、SMTP `2525`、域名 `smail.local`、数据目录 `./storage`。

```bash
cd server
mvn test
mvn spring-boot:run
```

健康检查：`curl http://127.0.0.1:8090/actuator/health`。

如果本机 Maven 缓存不能离线打包，可用 classpath 方式启动（开发环境已验证）：

```bash
cd server
mvn -o -q test-compile
mvn -o -q org.apache.maven.plugins:maven-dependency-plugin:3.7.0:build-classpath -Dmdep.outputFile=target/cp.txt
java -cp "target/classes:$(cat target/cp.txt)" com.smartmail.server.NativeMailServerApplication
```

有网络时也可以 `mvn -DskipTests package` 后运行 `java -jar target/smartmail-server-0.1.0-SNAPSHOT.jar`。

## 3. 配置

所有配置都可由环境变量覆盖：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SMARTMAIL_SERVER_BIND` | `127.0.0.1` | 内部 HTTP 绑定地址；生产改为 Core 可达的受控网卡 |
| `SMARTMAIL_SERVER_PORT` | `8090` | 内部 HTTP 端口 |
| `SMARTMAIL_NATIVE_SERVER_TOKEN` | `smartmail-server-dev-token` | Core 调用令牌，生产必须替换 |
| `SMARTMAIL_NATIVE_MAIL_DOMAIN` | `smail.local` | 原生邮箱域名 |
| `SMARTMAIL_NATIVE_STORAGE_PATH` | `./storage/native` | 邮件与附件根目录 |
| `SMARTMAIL_NATIVE_MAX_MESSAGE_BYTES` | `26214400` | 单封邮件上限（25 MiB） |
| `SMARTMAIL_NATIVE_MAX_ATTACHMENTS` | `50` | 单封邮件附件数上限 |
| `SMARTMAIL_NATIVE_CLEANUP_ORPHANS` | `false` | 是否在启动时清理无数据库记录的存储目录；确认数据库指向正确后再开启 |
| `SMARTMAIL_NATIVE_DELIVERY_RETRY_DELAY_MS` | `15000` | 临时失败的基础退避间隔 |
| `SMARTMAIL_SERVER_DB_URL` | `jdbc:h2:file:./storage/native-db;MODE=MySQL;...` | JDBC 地址 |
| `SMARTMAIL_SERVER_DB_USERNAME` / `_PASSWORD` / `_DRIVER` | `sa` / 空 / `org.h2.Driver` | 数据库凭据 |
| `SMARTMAIL_SERVER_SQL_INIT` | `always` | 使用 MySQL 时设为 `never` 并手工执行建表脚本 |
| `SMARTMAIL_NATIVE_SMTP_ENABLED` | `true` | 是否启动入站 SMTP |
| `SMARTMAIL_NATIVE_SMTP_BIND` | `0.0.0.0` | SMTP 绑定地址 |
| `SMARTMAIL_NATIVE_SMTP_PORT` | `2525` | 公网部署改为 `25` |
| `SMARTMAIL_NATIVE_SMTP_HOSTNAME` | `mx.smail.local` | EHLO/欢迎名 |
| `SMARTMAIL_NATIVE_SMTP_MAX_CONNECTIONS` | `50` | 并发连接上限 |
| `SMARTMAIL_NATIVE_SMTP_TIMEOUT_MS` | `300000` | 单连接读写超时 |
| `SMARTMAIL_NATIVE_SMTP_MAX_RECIPIENTS` | `100` | 单封收件人上限 |
| `SMARTMAIL_NATIVE_SMTP_TLS_ENABLED` | `false` | 启用 STARTTLS |
| `SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE` | 空 | PKCS12 密钥库路径 |
| `SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE_PASSWORD` | 空 | 密钥库口令 |
| `SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE_TYPE` | `PKCS12` | 密钥库类型 |
| `SMARTMAIL_NATIVE_DELIVERY_MODE` | `direct` | `relay`、`direct` 或 `disabled` |
| `SMARTMAIL_NATIVE_DELIVERY_POLL_MS` | `3000` | 投递轮询间隔 |
| `SMARTMAIL_NATIVE_DELIVERY_MAX_ATTEMPTS` | `5` | 临时失败最大尝试次数 |
| `SMARTMAIL_NATIVE_DELIVERY_LEASE_MS` | `1800000` | `DELIVERING` 租约，超时后重新排队 |
| `SMARTMAIL_NATIVE_DELIVERY_RETRY_DELAY_MS` | `15000` | 临时失败的基础退避间隔 |
| `SMARTMAIL_NATIVE_RELAY_HOST` | 空 | Relay 主机 |
| `SMARTMAIL_NATIVE_RELAY_PORT` | `587` | Relay 端口 |
| `SMARTMAIL_NATIVE_RELAY_USERNAME` / `_PASSWORD` | 空 | Relay 凭据 |
| `SMARTMAIL_NATIVE_RELAY_STARTTLS` | `true` | Relay STARTTLS |
| `SMARTMAIL_NATIVE_RELAY_STARTTLS_REQUIRED` | `true` | Relay 必须完成 STARTTLS 才认证/发信 |
| `SMARTMAIL_NATIVE_RELAY_SSL` | `false` | Relay 隐式 TLS（如 465 端口） |
| `SMARTMAIL_NATIVE_CONNECTION_TIMEOUT_MS` | `10000` | 出站连接超时 |
| `SMARTMAIL_NATIVE_TIMEOUT_MS` | `30000` | 出站读写超时 |

公网发信可选以下两种方式。

- **直投**。设置 `SMARTMAIL_NATIVE_DELIVERY_MODE=direct`，由 Server 查询收件域的 MX 记录并连接对方的 TCP 25 端口。先确认云主机允许出站连接，并为发件域配置身份认证。当前直投实现不签署 DKIM。
- **上游中继**。设置 `SMARTMAIL_NATIVE_DELIVERY_MODE=relay`，按服务商提供的主机、端口、认证和 TLS 参数配置。使用本机独立中继时，确认该地址和端口实际由中继进程监听。

例如 SMail 监听 `0.0.0.0:25` 时，指向 `127.0.0.1:25` 的中继会把邮件送回自己的收信端口。该配置可用于本域回环测试，外部收件人会被拒绝。Server 检出此配置时会在启动日志中告警，并在外部收件人的 `lastError` 中提示检查中继地址和端口。切换投递方式后请重启 Server，分别验证本域和外域收件情况。

### MySQL 8

```bash
mysql -uroot -p -e 'CREATE DATABASE smartmail_native CHARACTER SET utf8mb4'
mysql -uroot -p smartmail_native < src/main/resources/db/mysql/01_native_mail.sql
export SMARTMAIL_SERVER_SQL_INIT=never
export SMARTMAIL_SERVER_DB_URL='jdbc:mysql://127.0.0.1:3306/smartmail_native?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC'
export SMARTMAIL_SERVER_DB_USERNAME=smartmail
export SMARTMAIL_SERVER_DB_PASSWORD='...'
export SMARTMAIL_SERVER_DB_DRIVER=com.mysql.cj.jdbc.Driver
```

已有 MySQL 数据库升级到本版本时，先执行 `01_native_mail.sql`（仅 `CREATE TABLE IF NOT EXISTS`，不改旧表），再执行 `02_native_mail_upgrade.sql`：

```bash
mysql -uroot -p smartmail_native < src/main/resources/db/mysql/02_native_mail_upgrade.sql
```

升级脚本增加 `native_submission.lease_token`、`native_submission_recipient.attempts`、`native_attachment(mailbox_id)` 索引，并把 `to_json`/`cc_json`/`recipients_json` 改为 `LONGTEXT`。新装只执行 `01_native_mail.sql`。H2 仅用于开发；旧 H2 结构不自动迁移，删除 `server/storage/native-db` 后重启（会丢失该开发库）。

### STARTTLS 证书

```bash
keytool -genkeypair -alias smtp -keyalg RSA -keysize 2048 -validity 365 \
  -dname "CN=mx.smail.example" -storetype PKCS12 \
  -keystore /etc/smail/smtp.p12 -storepass "$SMTP_TLS_PASS" -keypass "$SMTP_TLS_PASS"
export SMARTMAIL_NATIVE_SMTP_TLS_ENABLED=true
export SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE=/etc/smail/smtp.p12
export SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE_PASSWORD="$SMTP_TLS_PASS"
```

未配置 TLS 时，可以在 25 端口前放置 Postfix/HAProxy/stunnel 终止 TLS。Gmail/QQ 投递到未提供 STARTTLS 的 25 端口通常仍可完成，但生产环境应提供 TLS。

## 4. HTTP 示例

```bash
BASE=http://127.0.0.1:8090
TOKEN=smartmail-server-dev-token
H="X-SMail-Server-Token: $TOKEN"

# 创建
curl -sS -X POST "$BASE/internal/v1/native/mailboxes" -H "$H" \
  -H 'Content-Type: application/json' \
  -d '{"localPart":"review","displayName":"Review Agent"}'

# 按地址查询
curl -sS "$BASE/internal/v1/native/mailboxes?address=review%40smail.local" -H "$H"

# 列邮件
curl -sS "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID/messages?limit=50&offset=0" -H "$H"

# 读全文、原文、附件
curl -sS "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID/messages/$MESSAGE_ID" -H "$H"
curl -sS "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID/messages/$MESSAGE_ID/raw" -H "$H" -o mail.eml
curl -sS "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID/messages/$MESSAGE_ID/attachments/$ATTACHMENT_ID" -H "$H" -o file.bin

# 提交发信（202 只代表已接收）
curl -sS -X POST "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID/messages" -H "$H" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d '{"to":["friend@gmail.com"],"subject":"Hello","text":"Hi","html":"<p>Hi</p>"}'

# 查询实际投递状态
curl -sS "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID/submissions/$SUBMISSION_ID" -H "$H"

# 永久删除：必须输入完整地址
curl -sS -X DELETE "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID" -H "$H" \
  -H 'Content-Type: application/json' \
  -d '{"confirmAddress":"review@smail.local"}'
```

删除后：

```bash
curl -i "$BASE/internal/v1/native/mailboxes/$MAILBOX_ID" -H "$H"
# 410 {"code":"MAILBOX_DELETED",...,"mailboxId":"...","address":"...","deletedAt":"..."}
```

SMTP 拒收可以用 `swaks` 或 Python：

```bash
swaks --to ghost@smail.local --server 127.0.0.1:2525 --quit-after RCPT
# -> 550 5.1.1 User unknown
```

```python
import smtplib
with smtplib.SMTP('127.0.0.1', 2525, timeout=10) as s:
    s.ehlo(); s.mail('gmail.test@example.com')
    print(s.rcpt('ghost@smail.local'))  # (550, b'5.1.1 User unknown')
```

## 5. SMTP 行为

- 支持 `EHLO/HELO`、`MAIL FROM`、`RCPT TO`、`DATA`、`RSET`、`NOOP`、`QUIT`、`VRFY`、`HELP`；配置 TLS 时支持 `STARTTLS`。
- 只接受本域名下**活动**原生邮箱，不转发第三方邮件，因此不是开放中继。
- 未知、已删除、非本域地址统一在 `RCPT TO` 返回 `550 5.1.1 User unknown`。
- 超过 `SMARTMAIL_NATIVE_MAX_MESSAGE_BYTES` 返回 `552 5.3.4`，存储失败返回 `451 4.3.0`。
- 相同 `Message-ID` 在同一邮箱内去重；重复投递不会产生第二条消息。
- 支持 UTF-8 主题/正文、普通附件、内联图片和作为附件保存的 `message/rfc822` 邮件；入站原文添加 `Received`/`Return-Path`，超过附件上限返回 `552`。
- 多收件人逐个投递并记录 `recipientResults`；每个收件人独立计数重试，已送达的收件人不会因其他收件人临时失败而重复接收，整体状态可能是 `PARTIAL`。
- 入站在 DATA 后对全部收件人加锁、校验并在同一事务写入；任一收件人已删除则整封回滚并返回 `451`，不会只落盘部分收件人。
- 启动时先完成删除恢复、终态 outbound raw 对账和可选的孤儿目录清理，再开放 SMTP/HTTP 流量；HTTP 默认只绑定 `127.0.0.1`，使用默认开发令牌时拒绝绑定非回环地址。

## 6. 测试

```bash
cd server
mvn test
```

当前 29 个测试：

| 测试类 | 覆盖 |
| --- | --- |
| `MailboxLifecycleTest` | 创建、重复冲突、令牌拒绝、错误确认地址、删除、删除幂等、DELETING 重试、同地址重建、旧 ID 410、框架参数/方法/路径 4xx、非法 localPart 查询 |
| `SmtpInboundTest` | 活动地址收信、未知地址 550、删除后 550、重建收信、附件、去重、删除重试不误删新邮箱、claim 残留恢复、多收件人并发删除 451、DATA 354 后删除收件人的原子回滚、DATA 未完整终止不落盘、无 Message-ID 去重、命名 text 附件、附件超限 552 |
| `SmtpTlsTest` | STARTTLS 握手后投递 |
| `OutboundSubmissionTest` | 提交/送达状态分离、Relay 回环、附件、Bcc、中文、幂等、删除后 submission 410、部分送达 `PARTIAL`、长主题校验 |
| `OutboundRetryTest` | 第一个收件人 4xx、第二个收件人成功时不饿死后者；已送达收件人只投递一次 |
| `OutboundRawFailureTest` | raw 文件缺失时按收件人重试耗尽进入 FAILED；submission/recipient 级 lease 过期旧 Worker 不能覆盖新结果；终端 raw 删除 |
| `SmtpLimitTest` | 超过邮件大小上限返回 552 且不落盘 |
| `OutboundFailureTest` | 202 已接收但 Relay 不可达时最终 FAILED |

最近一次本机结果：`tests=29 failures=0 errors=0 skipped=0`。手工启动（H2 新库、`smail.test`）还验证了创建 → SMTP 投递 → 列表读取 → 原文含 `Received`/`Return-Path` → 未知 RCPT `550 5.1.1` → 删除 → 删除后 RCPT `550 5.1.1` → 同地址重建新 ID → 旧 ID `GET 410` → 旧 ID 删除重试 `alreadyDeleted=true` 且新邮箱仍 `200`；非法地址查询 `400`、chunked `413`。

## 7. 上线检查

1. 域名 MX 指向 `mx.<domain>`，A/AAAA 指向公网主机；入站/出站 25 放行，PTR 与 HELO 名一致。
2. 配置 SPF、DKIM、DMARC；出站优先使用 Relay 并按其要求验证域名。
3. 配置 STARTTLS 证书，或在 Server 前放置 MTA 终止 TLS 和反垃圾。
4. 替换 `SMARTMAIL_NATIVE_SERVER_TOKEN`，HTTP 只允许 Core 网段访问；SMTP 25 对公网开放。
5. 使用 MySQL 时先执行建表脚本并设 `SMARTMAIL_SERVER_SQL_INIT=never`；持久化 `storage/native` 与数据库。
6. 同一数据库/存储目录只运行一个 Server 实例；当前删除等待与投递守卫是进程内的，多实例需要外部租约或行锁扩展。
7. 按[外测复验步骤](../docs/design/native-mail-server.md#5-外测复验步骤)完成真实 Gmail/QQ 双向投递和删除后 `550` 复核。

当前仓库环境没有项目域名、DNS、公网 25 端口和授权 Gmail/QQ 账号，因此真实公网互投和真实删除后 `550` 仍需在上述环境复验；本机协议测试和 Server 生命周期已通过。
