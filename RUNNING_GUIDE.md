# SMail 运行与部署指南

本地可用 H2 快速启动，也可用 MySQL 8 验证数据持久化。本页的命令对应当前 Web、Spring Boot 和 FastAPI 实现。目标环境与产品验收以 [CONTEXT.md](CONTEXT.md) 为准。

## 本地运行

后端使用 JDK 17+ 和 Maven，Agent 使用 Python 3.10+。前端按 `package-lock.json` 安装，使用 Node.js 22.22.2 或更新的 22.x，或 24.15.0 或更新的 24.x。

在仓库根目录开三个终端，分别运行下面的命令。Windows 安装依赖后也可执行 `.\start-all.ps1`，脚本会联动调整被占用的端口。需要指定 Python 时可传入 `-PythonExe`。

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

**Vue 工作台 · 5173**

```bash
cd frontend
npm ci
npm run dev
```

打开 <http://127.0.0.1:5173>。本地 `dev` 模式默认创建 `demo@smartmail.local`、`teacher@smartmail.local`、`alice@smartmail.local`，密码均为 `Password123!`，可用于验证站内投递。Spring Boot 健康检查在 `/actuator/health`，API 文档在 `/swagger-ui.html`。手动更换端口时，前端通过 `VITE_API_TARGET` 指向后端，Agent 通过 `SMARTMAIL_BACKEND_BASE_URL` 指向后端，后端通过 `SMARTMAIL_AGENT_BASE_URL` 指向 Agent。

登录后可在「设置 → AI 插件配置」里填个人模型及 API Key，并测试连通性。AI 服务可使用规则回退。查看摘要、写作或简报时，可通过界面显示的模式核对本次是否调用了模型。

## MySQL 8 持久化运行

在目标 MySQL 实例初始化数据库时执行 [01_schema.sql](./backend/src/main/resources/db/mysql/01_schema.sql)。已初始化、但还没有统一收件箱账号表的旧 MySQL 库执行一次 [03_mail_accounts.sql](./backend/src/main/resources/db/mysql/03_mail_accounts.sql)。已经执行过 03、但还没有 Provider 连接列的库再执行一次 [04_provider_connections.sql](./backend/src/main/resources/db/mysql/04_provider_connections.sql)；已经执行过 03/04、但还没有正文重试标记的库再执行 [05_provider_body_retry.sql](./backend/src/main/resources/db/mysql/05_provider_body_retry.sql)。两个脚本都逐列检查，可重复执行。持久化配置由部署环境提供，MySQL profile 启动时不会自动执行建表 SQL。升级顺序为先备份、执行对应 SQL、再启动新版本。用下列命令启用此配置。

```bash
cd backend
java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=mysql --server.address=127.0.0.1
```

| 环境变量 | 配置说明 |
| --- | --- |
| `SMARTMAIL_DB_URL`、`SMARTMAIL_DB_USERNAME`、`SMARTMAIL_DB_PASSWORD` | MySQL 连接与应用专用账号 |
| `SMARTMAIL_STORAGE_PATH` | 持久化附件目录的绝对路径，运行用户需有读写权限 |
| `SMARTMAIL_TOKEN_SECRET` | 后端签名密钥，缺省也用作现有模型凭据的加密密钥来源。重启和升级应保留已有密钥配置 |
| `SMARTMAIL_INTERNAL_TOKEN` | Agent 和后端共享的内部工具令牌 |
| `SMARTMAIL_AGENT_PLUGIN_TOKEN` | 后端和 Agent 共享的插件令牌 |
| `SMARTMAIL_AGENT_BASE_URL`、`SMARTMAIL_BACKEND_BASE_URL` | 分别配置于后端和 Agent，指向对方的服务端地址 |
| `SMARTMAIL_DEMO_SEED` | 线上设为 `false`，使用独立数据库 |
| `SMARTMAIL_PROVIDER_ALLOWED_HOSTS` | 允许用户连接的非公网邮件服务器主机名，逗号分隔；项目邮箱不受此限制 |
| `SMARTMAIL_PROVIDER_ALLOW_PRIVATE_NETWORKS` | 开发/受控内网可设为 `true`；生产默认 `false`，阻止回环、私网、链路本地和 CGNAT 目标 |
| `SMARTMAIL_PROVIDER_CONNECT_TIMEOUT_MS`、`SMARTMAIL_PROVIDER_READ_TIMEOUT_MS` | IMAP/SMTP 连接与读取超时 |
| `SMARTMAIL_PROJECT_IMAP_SECURITY`、`SMARTMAIL_PROJECT_SMTP_SECURITY` | 项目邮箱 TLS 方式，取 `SSL`、`STARTTLS` 或 `NONE`，默认 `SSL` |

## 真实邮箱联调

先准备一个可用于授权的 Gmail 测试账号和一个可开通 IMAP/SMTP 的 QQ 测试账号。Google Cloud 项目中启用 Gmail API，设置 OAuth 同意屏幕并加入测试用户，创建 Web OAuth 客户端。回调地址须与应用配置相同，本地联调可先登记回环地址。本地回调可登记为 `http://127.0.0.1:5173/api/v1/mail-accounts/gmail/callback`，并作为 `SMARTMAIL_GMAIL_CALLBACK` 配置到后端，同时设置 `SMARTMAIL_GMAIL_CLIENT_ID` 和 `SMARTMAIL_GMAIL_CLIENT_SECRET`。从与回调相同的地址打开工作台，以便浏览器保留授权会话。QQ 通过邮箱设置开通 IMAP/SMTP 并生成邮箱授权码。通用连接可填写另一套 IMAP/SMTP 服务器的主机、端口和 TLS 方式，先调用连接测试再绑定。QQ 与通用连接会校验 SMTP 是否提供 `AUTH`，项目邮箱按部署配置处理。用户自填主机默认只能访问公网地址；内网邮件服务需要加入 `SMARTMAIL_PROVIDER_ALLOWED_HOSTS`，或在受控开发环境显式开启私网访问。凭据只通过本机或服务器的受限配置提供。

公网阶段准备团队控制的域名与 DNS 管理权限，并选定应用主机及邮件基础设施。应用主机承载 HTTPS 工作台、Spring Boot、Agent 和 MySQL。若自托管邮件服务，先向云商确认公网 IP、入站与出站 TCP 25 以及 PTR，按选定邮件服务配置 MX、SPF、DKIM、DMARC 和 TLS。若采用托管邮箱或出站 Relay，按其账号开通、认证和 DNS 要求配套配置。项目邮箱 Provider 使用 `SMARTMAIL_PROJECT_MAIL_DOMAIN`、`SMARTMAIL_PROJECT_IMAP_HOST`、`SMARTMAIL_PROJECT_IMAP_PORT`、`SMARTMAIL_PROJECT_SMTP_HOST`、`SMARTMAIL_PROJECT_SMTP_PORT`，由运维配置服务地址。当前联调先在真实邮件服务中预开通测试邮箱，再在 SMail 连接。原生邮箱自助开通和永久删除需要按开发计划实现后再验收。通用 IMAP/SMTP 实现后，另用一套非 QQ 的服务器配置验证。HTTPS 环境设置 `SMARTMAIL_SESSION_COOKIE_SECURE=true`。线上设置独立的 `SMARTMAIL_ENCRYPTION_SECRET`，并与数据库备份分别保管。验收在真实 Gmail、QQ 和项目邮箱之间执行，以收件方实际收到为准。

## 真实服务器上线准备

1. 确认服务器、网站域名、DNS 权限和部署凭据。配置 HTTPS 反向代理，发布 `frontend/dist/`，为 `/auth/login` 和 `/mail` 等前端路由回落到 `index.html`，将 `/api/v1/` 转发到 Spring Boot。上传请求大小应允许业务约定的附件上限。
2. 从受限环境加载配置，替换开发环境的默认令牌和密钥。Agent、MySQL、Actuator、Swagger 和 `/internal/v1/tools/` 仅从受控网络访问。配置可接受的外部邮件服务器与模型服务出站范围、账号注册策略和登录限流，避免公开部署直接沿用开发默认值。
3. 将 MySQL 数据和附件目录持久化，记录数据库版本、备份恢复方式及实际部署的 Git 提交。先从服务器侧检查后端、Agent、数据库和外部邮箱服务商的连通性，再从服务器外测试 HTTPS 和实际收发。详细场景见 [V1 验收](CONTEXT.md#v1-验收) 和[真实联调记录](docs/design/unified-inbox.md#真实联调记录)。

## 构建和测试

| 模块 | 命令 |
| --- | --- |
| 后端 | 在 `backend/` 运行 `mvn clean test`，打包用 `mvn package` |
| Agent | 在 `agent/` 的虚拟环境安装 `pytest`，执行 `python -m pytest -q` |
| 前端 | 在 `frontend/` 执行 `npm ci` 后运行 `npm test` 和 `npm run build` |
