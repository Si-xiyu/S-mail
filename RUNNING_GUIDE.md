# SMail 运行与部署指南

本地可用 H2 快速启动，也可用 MySQL 8 验证数据持久化。本页的命令对应当前 Web、Spring Boot、FastAPI 和原生邮箱 Server 实现。目标环境与产品验收以 [CONTEXT.md](CONTEXT.md) 为准。

## 本地运行

后端使用 JDK 17+ 和 Maven，Agent 使用 Python 3.10+。前端按 `package-lock.json` 安装，使用 Node.js 22.22.2 或更新的 22.x，或 24.15.0 或更新的 24.x。

在仓库根目录开终端，分别运行下面的命令。只验证 Gmail/QQ 接入时可以不启动原生邮箱 Server；验证原生邮箱时再启动第四项。Windows 安装依赖后也可执行 `.\start-all.ps1`，脚本会联动调整被占用的端口。需要指定 Python 时可传入 `-PythonExe`。

**Agent · 8000**

```bash
cd agent
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

Windows 手动启动时用 `py -3.12 -m venv .venv` 创建环境，再用 `.\.venv\Scripts\python.exe` 执行上述的 `-m pip` 和 `-m uvicorn` 命令。Agent 的配置与健康检查见 [Agent 开发说明](./agent/README.md)。

**Spring Boot · 8080**

```bash
cd backend
mvn -DskipTests package
java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev --server.address=127.0.0.1
```

**原生邮箱 Server · 8090 / 2525（按需）**

```bash
cd server
mvn test
mvn spring-boot:run
```

默认域名 `smail.local`、HTTP `8090`、SMTP `2525`、数据目录 `server/storage/`。接口、配置、TLS、Relay 和测试见 [Server 说明](./server/README.md) 与 [Core 对接契约](./docs/design/native-mail-core-contract.md)。

**Vue 工作台 · 5173**

```bash
cd frontend
npm ci
npm run dev
```

打开 <http://127.0.0.1:5173>。本地 `dev` 模式默认创建 `demo@smartmail.local`、`teacher@smartmail.local`、`alice@smartmail.local`，密码均为 `Password123!`，可用于验证站内投递。Spring Boot 健康检查在 `/actuator/health`，API 文档在 `/swagger-ui.html`。手动更换端口时，前端通过 `VITE_API_TARGET` 指向后端，Agent 通过 `SMARTMAIL_BACKEND_BASE_URL` 指向后端，后端通过 `SMARTMAIL_AGENT_BASE_URL` 指向 Agent。

登录后可在「设置 → AI 插件配置」里填个人模型及 API Key，并测试连通性。AI 服务可使用规则回退。查看摘要、写作或简报时，可通过界面显示的模式核对本次是否调用了模型。

## MySQL 8 持久化运行

在目标 MySQL 实例初始化数据库时只执行 [01_schema.sql](./backend/src/main/resources/db/mysql/01_schema.sql)：新装库已包含全部表（含 `bot_session`、`bot_message` 和 `notification_state`），无需再执行增量脚本。已初始化的旧 MySQL 库先备份，再按脚本编号从小到大补齐该库实际缺少的增量脚本：`03_mail_accounts.sql`、`04_agent_send_approval.sql`（含早期审批表的 `ALTER TABLE` 升级）、`05_provider_connections.sql`、`06_agent_keys.sql`、`07_native_mail.sql`、`08_provider_body_retry.sql`、`09_native_address_width.sql`、`10_bot_sessions.sql`、`11_notification_state.sql`、`12_agent_key_bot_binding.sql`、`13_agent_trigger.sql`。这些脚本只新增或调整结构，不删除表和既有数据；升级必须在原库增量执行，不要删库重建，已有 `agent_send_request` 审批记录和邮件数据必须保留。已应用的非幂等脚本（如 `03_mail_accounts.sql`）按脚本注释跳过，其余脚本可重复执行。所有脚本都在连接时选定的目标库内执行；`11_notification_state.sql` 为同时供 SQLite v2 迁移与 H2 开发态复用的跨方言脚本，不含 `USE` 语句，MySQL 必须在命令中连接 `smartmail` 库。

```bash
# 在仓库根目录执行；新装只跑 01，旧库按编号补齐实际缺少的增量脚本。
mysql -u root -p smartmail < backend/src/main/resources/db/mysql/01_schema.sql
mysql -u root -p smartmail < backend/src/main/resources/db/mysql/11_notification_state.sql
```

持久化配置由部署环境提供，MySQL profile 启动时不会自动执行建表 SQL。用下列命令启用此配置。

可选的 Key → 内置 Bot 绑定表 `agent_key_bot_binding` 已包含在全新安装的 `01_schema.sql` 中。旧库在完成 Key 相关迁移后执行 `12_agent_key_bot_binding.sql`；该脚本不含 `USE`，SQLite 客户端迁移和 H2 开发档可原样执行，请在 MySQL 命令中显式指定库名：

```bash
mysql -u root -p smartmail < backend/src/main/resources/db/mysql/12_agent_key_bot_binding.sql
```

触发引擎表 `agent_trigger` 已包含在全新安装的 `01_schema.sql` 中；旧库执行 `13_agent_trigger.sql`。该脚本同样不含 `USE`，SQLite v4 使用对应的 `db/sqlite/04_agent_trigger.sql`：

```bash
mysql -u root -p smartmail < backend/src/main/resources/db/mysql/13_agent_trigger.sql
```

```bash
cd backend
java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=mysql --server.address=127.0.0.1
```

| 环境变量 | 配置说明 |
| --- | --- |
| `SMARTMAIL_DB_URL`、`SMARTMAIL_DB_USERNAME`、`SMARTMAIL_DB_PASSWORD` | MySQL 连接与应用专用账号 |
| `SMARTMAIL_STORAGE_PATH` | 持久化附件目录的绝对路径，运行用户需有读写权限 |
| `SMARTMAIL_TOKEN_SECRET` | 后端签名密钥，缺省也用作现有模型凭据的加密密钥来源。重启和升级应保留已有密钥配置 |
| `SMARTMAIL_INTERNAL_TOKEN` | Agent、后端和内部 Key 校验/撤销接口共享的令牌；非 dev 环境不提供默认值，未配置时内部接口拒绝访问 |
| `SMARTMAIL_AGENT_PLUGIN_TOKEN` | 后端和 Agent 共享的插件令牌 |
| `SMARTMAIL_AGENT_BASE_URL`、`SMARTMAIL_BACKEND_BASE_URL` | 分别配置于后端和 Agent，指向对方的服务端地址 |
| `SMARTMAIL_DEMO_SEED` | 线上设为 `false`，使用独立数据库 |
| `SMARTMAIL_NATIVE_SERVER_BASE_URL` | Core 访问 SMail Server 的内部 HTTP 地址，例如 `http://127.0.0.1:8090` |
| `SMARTMAIL_NATIVE_SERVER_TOKEN` | Core 与 Server 共享的内部令牌，必须与 Server 侧一致 |
| `SMARTMAIL_NATIVE_MAIL_DOMAIN` | 原生邮箱域名，例如 `smail.example` |
| `SMARTMAIL_NATIVE_CONNECT_TIMEOUT_MS`、`SMARTMAIL_NATIVE_READ_TIMEOUT_MS` | Core→Server HTTP 连接／读取超时 |
| `SMARTMAIL_NATIVE_MAX_RAW_BYTES` | 直接读取原文的上限，超过时改用详情与附件接口拼装 |
| `SMARTMAIL_PROVIDER_ALLOWED_HOSTS` | 允许用户连接的非公网邮件服务器主机名，逗号分隔；项目邮箱不受此限制 |
| `SMARTMAIL_PROVIDER_ALLOW_PRIVATE_NETWORKS` | 开发/受控内网可设为 `true`；生产默认 `false`，阻止回环、私网、链路本地和 CGNAT 目标 |
| `SMARTMAIL_PROVIDER_CONNECT_TIMEOUT_MS`、`SMARTMAIL_PROVIDER_READ_TIMEOUT_MS` | IMAP/SMTP 连接与读取超时 |
| `SMARTMAIL_PROJECT_IMAP_SECURITY`、`SMARTMAIL_PROJECT_SMTP_SECURITY` | 项目邮箱 TLS 方式，取 `SSL`、`STARTTLS` 或 `NONE`，默认 `SSL` |

## 原生邮箱（Core + SMail Server）

原生邮箱由独立进程 SMail Server 管理地址、邮件存储和公网 SMTP；Spring Boot Core 只通过 `/internal/v1/native/**` 调用。Server 的运行方式、SMTP 行为和配置见 `server/README.md`（来自 `dev/server` 分支，集成时合入）。Core 侧接口与删除时序见[原生邮箱 Core 集成契约](./docs/design/native-mailbox-core-integration.md)。

**启动顺序与端口**

1. 先启动 Server：默认 HTTP `127.0.0.1:8090`、SMTP `0.0.0.0:2525`、域名 `smail.local`、数据 `./storage/native`。生产必须替换 `SMARTMAIL_NATIVE_SERVER_TOKEN`，并把 HTTP 限制在 Core 网段。
2. 再启动 Core，设置 `SMARTMAIL_NATIVE_SERVER_BASE_URL`、`SMARTMAIL_NATIVE_SERVER_TOKEN` 和 `SMARTMAIL_NATIVE_MAIL_DOMAIN`。Core 的注册表迁移使用 `07_native_mail.sql`。
3. 关闭工作台前端后，Core 的 `/api/v1/native-mailboxes`、同步、读取和发信仍然可用；SMTP 入站由 Server 独立接收。
4. 健康检查：Core `GET /actuator/health`，Server `GET /actuator/health`；Server API 需要 `X-SMail-Server-Token`。

**最小验证**

```bash
# 按上文配置并启动原生邮箱服务与 Core 后，登录创建邮箱。
# TOKEN 取自登录响应，MAILBOX_ID 取自本次创建响应的 data.id。
curl -sS -X POST http://127.0.0.1:8080/api/v1/native-mailboxes \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"localPart":"review","displayName":"Review Agent"}'

# 从外部 SMTP 客户端投递（本机端口 2525；生产为 25）
python3 - <<'PY'
import smtplib
from email.message import EmailMessage
m=EmailMessage(); m['From']='alice@example.net'; m['To']='review@smail.local'
m['Subject']='Hello'; m.set_content('Hi')
with smtplib.SMTP('127.0.0.1',2525) as s: s.send_message(m)
PY

# 同步并读取
curl -sS -X POST http://127.0.0.1:8080/api/v1/native-mailboxes/$MAILBOX_ID/sync -H "Authorization: Bearer $TOKEN"
curl -sS "http://127.0.0.1:8080/api/v1/workspace/mail-items?view=inbox&accountId=$MAILBOX_ID" -H "Authorization: Bearer $TOKEN"

# 永久删除：确认地址必须与邮箱完全一致；失败可重复调用同一 ID
curl -sS -X DELETE http://127.0.0.1:8080/api/v1/native-mailboxes/$MAILBOX_ID \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"confirmAddress":"review@smail.local"}'
```

删除后用 `smtplib` 对同地址执行 `RCPT TO` 应得到 `550 5.1.1 User unknown`。同地址重新创建会得到新的 Core 邮箱 ID 和新的 Server UUID；旧 ID 的 `GET /api/v1/native-mailboxes/{oldId}` 应返回 `410`。

**本机回环联调脚本**：`scripts/e2e/README.md` 说明如何启动本地 SMTP sink、真实 Server 与 Core，并执行创建→入站→读取附件→删除→550→重建→发信→投递状态→重启持久化。

### SMail Server 配置

原生邮箱 Server 使用独立数据库和存储目录。生产必须替换共享令牌，并在 Core 侧配置 `SMARTMAIL_NATIVE_SERVER_BASE_URL` 和 `SMARTMAIL_NATIVE_SERVER_TOKEN`。

| 环境变量 | 配置说明 |
| --- | --- |
| `SMARTMAIL_SERVER_BIND`、`SMARTMAIL_SERVER_PORT`、`SMARTMAIL_NATIVE_SERVER_TOKEN` | 内部 HTTP 绑定地址、端口与 Core↔Server 共享令牌 |
| `SMARTMAIL_NATIVE_MAIL_DOMAIN` | 原生邮箱域名，例如 `smail.example` |
| `SMARTMAIL_NATIVE_STORAGE_PATH` | 原始邮件与附件根目录，运行用户需有读写权限 |
| `SMARTMAIL_SERVER_DB_URL`、`SMARTMAIL_SERVER_DB_USERNAME`、`SMARTMAIL_SERVER_DB_PASSWORD`、`SMARTMAIL_SERVER_DB_DRIVER` | Server 数据库连接；默认 H2 文件库 |
| `SMARTMAIL_SERVER_SQL_INIT` | 默认 `always`；使用 MySQL 时先执行 `server/src/main/resources/db/mysql/01_native_mail.sql`，再设为 `never` |
| `SMARTMAIL_NATIVE_SMTP_ENABLED`、`SMARTMAIL_NATIVE_SMTP_BIND`、`SMARTMAIL_NATIVE_SMTP_PORT`、`SMARTMAIL_NATIVE_SMTP_HOSTNAME` | 入站 SMTP 开关、绑定地址、端口和 EHLO 名；公网改为 `0.0.0.0:25` |
| `SMARTMAIL_NATIVE_SMTP_TLS_ENABLED`、`SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE`、`SMARTMAIL_NATIVE_SMTP_TLS_KEYSTORE_PASSWORD` | 可选 STARTTLS 与 PKCS12 证书 |
| `SMARTMAIL_NATIVE_DELIVERY_MODE` | `relay`（推荐）、`direct` 或 `disabled` |
| `SMARTMAIL_NATIVE_RELAY_HOST`、`SMARTMAIL_NATIVE_RELAY_PORT`、`SMARTMAIL_NATIVE_RELAY_USERNAME`、`SMARTMAIL_NATIVE_RELAY_PASSWORD`、`SMARTMAIL_NATIVE_RELAY_STARTTLS`、`SMARTMAIL_NATIVE_RELAY_STARTTLS_REQUIRED`、`SMARTMAIL_NATIVE_RELAY_SSL` | 出站 Relay 配置；有凭据时默认要求 STARTTLS |
| `SMARTMAIL_NATIVE_DELIVERY_MAX_ATTEMPTS`、`SMARTMAIL_NATIVE_DELIVERY_POLL_MS`、`SMARTMAIL_NATIVE_DELIVERY_LEASE_MS` | 临时失败重试次数、轮询间隔与投递租约 |
| `SMARTMAIL_NATIVE_MAX_MESSAGE_BYTES`、`SMARTMAIL_NATIVE_MAX_ATTACHMENTS` | 邮件大小和附件数量上限 |
| `SMARTMAIL_NATIVE_DELIVERY_RETRY_DELAY_MS`、`SMARTMAIL_NATIVE_CLEANUP_ORPHANS` | 临时失败退避间隔与启动孤儿目录清理开关（默认关闭） |

## MCP 与触发 Hook

Core 在 `POST /mcp` 暴露 MCP Streamable HTTP（JSON-RPC 2.0），鉴权与 REST Agent API 相同：`X-SMail-Key: smk_...` 或 `Authorization: Bearer smk_...`。工具为 `smail_whoami`、`smail_list_messages`、`smail_search_messages`、`smail_get_message`、`smail_send_email`，邮箱范围由 Key 决定。协议与示例见 [Core MCP 网关与触发 Hook](./docs/api/mcp.md)。

触发器通过登录会话管理：`GET/POST /api/v1/agent-triggers`、`PATCH/DELETE /api/v1/agent-triggers/{id}`、`POST /api/v1/agent-triggers/{id}/test`。`MAIL_RECEIVED` 在 Core 把新 INBOX 邮件写入库并提交后触发；`SCHEDULE` 用 6 段 cron，由 `smartmail.agent-triggers.tick-ms` 控制轮询间隔（默认 15 秒）。目标可以是内置 Bot（生成 `kind=run` 会话）或 Webhook（带 `X-SMail-Signature` 的 HMAC 投递）。

本机一键演示（需要 Core、Server、Python Agent 已启动；Core 必须设置 `SMARTMAIL_AGENT_KEY_STUB_ENABLED=false`，否则发信校验走 stub 不认真实 Key）：

```powershell
powershell -NoProfile -File scripts/demo/run-demo.ps1
```

演示脚本与独立 MCP 客户端的说明见 [scripts/demo/README.md](./scripts/demo/README.md)。

### Core 在客户端、Server 在云端

按 [架构图](./docs/design/arch.svg) 的边界，Core 属于客户端（桌面/本机），云端只运行 SMail Server（SMTP 收信与原生邮箱存储），不要把 Core 部署到公网服务器。本机 Core 通过 `SMARTMAIL_NATIVE_SERVER_BASE_URL` 访问 Server 的 8090；该端口只绑回环，所以本地开发用 SSH 隧道：

```bash
ssh -i ~/.ssh/smail_demo -N -L 8090:127.0.0.1:8090 root@<server-ip>
```

一键跑通「本地 Core + 云端 Server + dsh 调 MCP」：

```powershell
powershell -NoProfile -File scripts/demo/local-mcp-demo.ps1 `
  -SshTarget root@<server-ip> -Domain example.com -SmtpHost mail.example.com
```

脚本会从服务器读取 `SMARTMAIL_NATIVE_SERVER_TOKEN`（也可用 `-ServerToken` 传入），启动 SQLite Core、创建原生邮箱与 Agent Key、投递一封真实 SMTP 邮件、同步，最后用 `dsh headless` 通过 MCP 读取。`dsh headless` 只认 `DEEPSEEK_API_KEY` 环境变量，不读桌面端账号登录态。

MCP 入口边界：请求体上限 1 MiB（`SMARTMAIL_MCP_MAX_REQUEST_BYTES`）；浏览器 `Origin` 默认只允许 localhost/127.0.0.1（`SMARTMAIL_MCP_ALLOWED_ORIGINS`）；发信按 REST 同一套约束校验，并写入 `agent_access_audit`（`action=SEND_MAIL`）。

## 真实邮箱联调

先准备一个可用于授权的 Gmail 测试账号和一个可开通 IMAP/SMTP 的 QQ 测试账号。Google Cloud 项目中启用 Gmail API，设置 OAuth 同意屏幕并加入测试用户，创建 Web OAuth 客户端。回调地址须与应用配置相同，本地联调可先登记回环地址。本地回调可登记为 `http://127.0.0.1:5173/api/v1/mail-accounts/gmail/callback`，并作为 `SMARTMAIL_GMAIL_CALLBACK` 配置到后端，同时设置 `SMARTMAIL_GMAIL_CLIENT_ID` 和 `SMARTMAIL_GMAIL_CLIENT_SECRET`。从与回调相同的地址打开工作台，以便浏览器保留授权会话。QQ 通过邮箱设置开通 IMAP/SMTP 并生成邮箱授权码。通用连接可填写另一套 IMAP/SMTP 服务器的主机、端口和 TLS 方式，先调用连接测试再绑定。QQ 与通用连接会校验 SMTP 是否提供 `AUTH`，项目邮箱按部署配置处理。用户自填主机默认只能访问公网地址；内网邮件服务需要加入 `SMARTMAIL_PROVIDER_ALLOWED_HOSTS`，或在受控开发环境显式开启私网访问。凭据只通过本机或服务器的受限配置提供。

外部 Agent 联调前可设置 `SMARTMAIL_AGENT_KEY_STUB_ENABLED=true` 并用 `smartmail.agent-keys.stub.keys` 配置开发 Key；真实 Key 管理接入后必须关闭。`SMARTMAIL_AGENT_SUBMITTING_TIMEOUT_SECONDS` 控制提交中请求转为待确认的等待时间，默认 600 秒；`SMARTMAIL_AGENT_MAX_ATTACHMENT_TOTAL_BYTES` 控制单次 Agent 发信附件总大小，默认 20MB；`SMARTMAIL_AGENT_MAX_REQUEST_BYTES` 控制 Agent 发信 JSON 请求体大小，默认 32MB。非开发环境必须配置独立的 `SMARTMAIL_INTERNAL_TOKEN`。接口与样例见 [Agent 发信与审批 API](./docs/api/agent-send-approval.md)。

公网阶段准备团队控制的域名与 DNS 管理权限，并选定应用主机及邮件基础设施。应用主机承载 HTTPS 工作台、Spring Boot、Agent、MySQL 和 SMail Server。若自托管邮件服务，先向云商确认公网 IP、入站与出站 TCP 25 以及 PTR，按选定邮件服务配置 MX、SPF、DKIM、DMARC 和 TLS。若采用托管邮箱或出站 Relay，按其账号开通、认证和 DNS 要求配套配置。项目邮箱 Provider 使用 `SMARTMAIL_PROJECT_MAIL_DOMAIN`、`SMARTMAIL_PROJECT_IMAP_HOST`、`SMARTMAIL_PROJECT_IMAP_PORT`、`SMARTMAIL_PROJECT_SMTP_HOST`、`SMARTMAIL_PROJECT_SMTP_PORT`，由运维配置服务地址。当前联调先在真实邮件服务中预开通测试邮箱，再在 SMail 连接。通用 IMAP/SMTP 实现后，另用一套非 QQ 的服务器配置验证。HTTPS 环境设置 `SMARTMAIL_SESSION_COOKIE_SECURE=true`。线上设置独立的 `SMARTMAIL_ENCRYPTION_SECRET`，并与数据库备份分别保管。验收在真实 Gmail、QQ 和项目邮箱之间执行，以收件方实际收到为准。

### 原生邮箱公网验收

原生邮箱不依赖预开通的 IMAP/SMTP 账号。按 [Server 上线检查](./server/README.md#7-上线检查) 配置域名 MX、A/AAAA、SPF、DKIM、DMARC、PTR 和 25 端口后：

1. 由 Core 调用 Server 创建 `review@<项目域名>`，签发 Key。
2. 从授权的 Gmail/QQ 地址发信，确认 Server 日志出现 `250 2.0.0 Ok`，并用 Core 读到原文与附件。
3. 从 Server 提交回信，轮询 submission 到 `DELIVERED`，在对端实际收件箱确认。
4. 删除邮箱并重新投递，确认 `RCPT TO` 返回 `550 5.1.1 User unknown`；同地址重建后确认新 ID、空邮箱、旧 ID `410`。
5. 记录 Git 提交、脱敏地址、SMTP 响应、邮件头和收件方证据到[实施与验收记录](./docs/design/unified-inbox.md)。

当前仓库环境没有项目域名、DNS、公网 25 端口和授权 Gmail/QQ 账号，真实公网互投尚需在部署环境复验；本地协议和生命周期测试见 [Server 说明](./server/README.md#6-测试)。

## 真实服务器上线准备

1. 确认服务器、网站域名、DNS 权限和部署凭据。配置 HTTPS 反向代理，发布 `frontend/dist/`，为 `/auth/login` 和 `/mail` 等前端路由回落到 `index.html`，将 `/api/v1/` 转发到 Spring Boot。上传请求大小应允许业务约定的附件上限。
2. 从受限环境加载配置，替换开发环境的默认令牌和密钥。Agent、MySQL、Actuator、Swagger 和 `/internal/v1/tools/` 仅从受控网络访问。配置可接受的外部邮件服务器与模型服务出站范围、账号注册策略和登录限流，避免公开部署直接沿用开发默认值。
3. 将 MySQL 数据和附件目录持久化，记录数据库版本、备份恢复方式及实际部署的 Git 提交。先从服务器侧检查后端、Agent、数据库和外部邮箱服务商的连通性，再从服务器外测试 HTTPS 和实际收发。详细场景见 [V1 验收](CONTEXT.md#v1-验收) 和[真实联调记录](docs/design/unified-inbox.md#真实联调记录)。

## 构建和测试

| 模块 | 命令 |
| --- | --- |
| 后端 | 在 `backend/` 运行 `mvn clean test`，打包用 `mvn package` |
| 原生邮箱 Server | 在 `server/` 运行 `mvn test`，打包用 `mvn package` |
| Agent | 在 `agent/` 的虚拟环境安装 `pytest`，执行 `python -m pytest -q` |
| 前端 | 在 `frontend/` 执行 `npm ci` 后运行 `npm test` 和 `npm run build` |
