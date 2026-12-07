# 第三方邮箱 Provider 契约（A01.1–A01.3）

本文是工作台 Agent、Core 与集成方对接第三方邮箱连接时的稳定契约。产品规则以 [CONTEXT.md](../../CONTEXT.md) 为准，工作包见[开发计划](../../开发计划.md)。真实账号联调结果单独记录在 [A01 联调记录](../design/a01-provider-verification.md)。

## 连接方式

| `provider` | `preset` | 服务器来源 | 兼容说明 |
| --- | --- | --- | --- |
| `GMAIL` | — | Google Gmail API | 只走 OAuth，不使用本页的密码/授权码连接接口 |
| `QQ` | `QQ` | 默认 `imap.qq.com:993`、`smtp.qq.com:465` | 保留原 `{provider,email,secret}` 载荷；支持 `@qq.com`、`@foxmail.com` |
| `PROJECT` | `PROJECT` | `SMARTMAIL_PROJECT_IMAP_*`、`SMARTMAIL_PROJECT_SMTP_*` | 保留原项目邮箱行为；地址须属于 `SMARTMAIL_PROJECT_MAIL_DOMAIN` |
| `CUSTOM` | `CUSTOM` | 请求中的 `imapHost` / `smtpHost` 等 | 通用 IMAP/SMTP，可配置主机、端口和 TLS |

`imapSecurity` / `smtpSecurity` 接受 `SSL`、`STARTTLS`、`NONE`；`TLS`、`SSL_TLS` 归一化为 `SSL`，`PLAIN` 归一化为 `NONE`。自定义服务器未填安全方式时，993/465 端口默认 `SSL`，其他端口默认 `STARTTLS`。

用户自填端点默认只允许公网地址，服务端在每次连接时解析并拒绝回环、私网、链路本地、CGNAT 和 IPv6 唯一本地地址。受控内网邮件服务通过 `SMARTMAIL_PROVIDER_ALLOWED_HOSTS` 加入允许列表；`PROJECT` 预设使用部署配置，不做该限制。QQ 和自定义连接还要求 SMTP 提供 `AUTH`，避免把只接收的 SMTP 端点误判为可发信。

## 账号模型与迁移

`mail_account` 继续作为邮箱连接的身份：

| 列 | 含义 |
| --- | --- |
| `id` | 稳定的邮箱连接内部 ID；Core Key、审批和邮箱条目继续以它关联 |
| `provider` | `GMAIL` / `QQ` / `PROJECT` / `CUSTOM` |
| `email` | 已连接邮箱地址 |
| `credential` | 加密后的授权码、应用密码或 Gmail refresh token；不得返回或记录明文 |
| `sync_cursor` | Provider 同步游标；IMAP 重绑时清空，Gmail 保留 history 游标 |
| `preset`, `imap_host`, `imap_port`, `imap_security`, `smtp_host`, `smtp_port`, `smtp_security` | 非敏感连接配置；旧行可为空，按 provider 默认值解析 |

迁移顺序：

- 新库只执行 [`01_schema.sql`](../../backend/src/main/resources/db/mysql/01_schema.sql)。
- 从引入统一收件箱之前的旧库升级，执行 [`03_mail_accounts.sql`](../../backend/src/main/resources/db/mysql/03_mail_accounts.sql)。
- 已经执行过 `03_mail_accounts.sql`、但还没有 Provider 连接列的库，执行 [`04_provider_connections.sql`](../../backend/src/main/resources/db/mysql/04_provider_connections.sql)。该脚本逐列检查，可重复执行。
- 已经执行过 `03`/`04`、但还没有正文重试标记的库，执行 [`05_provider_body_retry.sql`](../../backend/src/main/resources/db/mysql/05_provider_body_retry.sql)。该脚本会补充 `needs_body` 列，并把旧占位邮件标记为待补全。

旧 `QQ` / `PROJECT` 行没有连接配置时，仍按原 QQ 预设或部署配置同步，不需要重新授权。连接配置只在绑定或重新绑定时写入。

重新绑定同一 `provider + email` 时：

- 连接配置未变，仅更新凭据，保留已导入条目、IMAP 同步游标和 Gmail history 游标。
- IMAP 主机、端口或 TLS 变化时，清空同步游标、删除该账号的远端消息链接，并把旧条目标记为删除。消息身份命名空间包含连接配置，因此新服务器即使复用相同文件夹、UIDVALIDITY 和 UID，也不会覆盖或操作旧服务器的消息。Gmail 重授权不清空 history 游标。
- 旧 QQ/PROJECT 行首次成功同步后会把解析出的端点写回账号，之后部署配置变化不会让旧行静默跟随新服务器。

## REST 接口

以下路径均省略 `/api/v1` 前缀，并需要 `Authorization: Bearer <token>`。JSON 响应仍为 `{code,message,data}`。

### 连接测试

`POST /mail-accounts/test`

请求字段与绑定接口相同。测试不会创建账号，也不会回显 `secret`。

```json
{
  "provider": "CUSTOM",
  "email": "me@example.net",
  "secret": "app-password",
  "imapHost": "imap.example.net",
  "imapPort": 143,
  "imapSecurity": "STARTTLS",
  "smtpHost": "smtp.example.net",
  "smtpPort": 587,
  "smtpSecurity": "STARTTLS"
}
```

成功响应示例：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "ok": true,
    "imapOk": true,
    "imapMessage": "IMAP 连接成功（发现 3 个邮件文件夹）",
    "smtpOk": true,
    "smtpMessage": "SMTP 连接成功",
    "preset": "CUSTOM",
    "imapHost": "imap.example.net",
    "imapPort": 143,
    "imapSecurity": "STARTTLS",
    "smtpHost": "smtp.example.net",
    "smtpPort": 587,
    "smtpSecurity": "STARTTLS",
    "folders": [
      {"remoteName": "INBOX", "localFolder": "INBOX", "messageCount": 12, "unreadCount": 3},
      {"remoteName": "Sent Messages", "localFolder": "SENT", "messageCount": 20, "unreadCount": 0}
    ]
  }
}
```

认证失败、SMTP 未提供 `AUTH` 或地址被主机策略拒绝时，`data.ok` 为 `false`，分别读取 `imapMessage` 与 `smtpMessage`。参数、预设或主机策略错误也可直接返回 HTTP `400`。

### 绑定

`POST /mail-accounts`

兼容旧载荷：

```json
{"provider": "QQ", "email": "user@qq.com", "secret": "qq-auth-code"}
```

自定义服务器：

```json
{
  "provider": "CUSTOM",
  "email": "me@example.net",
  "secret": "app-password",
  "preset": "CUSTOM",
  "imapHost": "imap.example.net",
  "imapPort": 143,
  "imapSecurity": "STARTTLS",
  "smtpHost": "smtp.example.net",
  "smtpPort": 587,
  "smtpSecurity": "STARTTLS"
}
```

成功返回 `{"id": 42}`。服务端先做 IMAP 与 SMTP 连接测试，任一侧失败返回 `400`，不创建账号。同一用户、provider、邮箱重复绑定时更新凭据与配置，`revision` 递增；IMAP 连接配置变化时清空游标并隔离旧消息身份。

### 列表

`GET /mail-accounts`

返回非敏感状态和连接配置。`credential` 永不返回：

```json
{
  "id": 42,
  "provider": "CUSTOM",
  "email": "me@example.net",
  "connected": true,
  "lastSyncedAt": "2026-12-07T21:00:00",
  "syncError": null,
  "preset": "CUSTOM",
  "imapHost": "imap.example.net",
  "imapPort": 143,
  "imapSecurity": "STARTTLS",
  "smtpHost": "smtp.example.net",
  "smtpPort": 587,
  "smtpSecurity": "STARTTLS"
}
```

### 同步与断开

- `POST /mail-accounts/{id}/sync`：返回 `{"imported": n}`。首次同步导入最近邮件，后续按游标增量同步；同一远端 UID 不重复导入。历史回填每次最多推进 10 封，遇到单封读取失败时保持当前 floor 重试，不跳过更早的 UID；正向游标在 UID 查询失败处停止。
- 正文流或 MIME 解析暂时失败时，邮件先以占位条目显示，远端链接标记 `needs_body`；下一次同步即使游标已前进，也会把该远端键作为重试键重新抓取并补全同一邮件。正文过大等确定性限制则保留占位但不设重试标记。
- `DELETE /mail-accounts/{id}`：清除本地凭据并保留已导入邮件条目。Gmail 额外尝试远端撤销授权；IMAP/SMTP 断开后后续同步返回 `400`，远端操作停止。

### Gmail OAuth

`POST /mail-accounts/gmail/authorize` 与 `GET /mail-accounts/gmail/callback` 保持原流程。回调成功后写回 `GMAIL` 行，不经过 `CUSTOM` 配置字段。

## 错误约定

| 场景 | HTTP | 说明 |
| --- | --- | --- |
| 未登录/令牌无效 | 401 | 所有邮箱账号接口 |
| 参数缺失、provider/preset/TLS 值不支持 | 400 | 校验失败；未知 TLS 值不会被静默降级 |
| IMAP/SMTP 认证或连通性失败 | 400（绑定） | 返回脱敏的协议错误 |
| 账号不存在或不属于当前用户 | 404 | 不泄露其他用户账号 |
| 账号已断开后同步 | 400 | 先重新绑定 |
| 自定义主机解析失败或被主机策略拒绝 | 400 | 检查主机或部署允许列表 |

## 给工作台 Agent 的样例

1. 表单提交前调用 `POST /mail-accounts/test`，分别展示 IMAP/SMTP 结果和发现的文件夹。
2. 测试通过后调用 `POST /mail-accounts`，只保存返回的 `id`，不要把 `secret` 写入 localStorage 或日志。
3. 列表页读取 `GET /mail-accounts` 的 `provider`、`preset`、`imapHost`、`smtpHost`、`connected`、`syncError`。
4. 同步按钮调用 `POST /mail-accounts/{id}/sync`；断开按钮调用 `DELETE /mail-accounts/{id}`。
5. 旧版 QQ/PROJECT 表单可以继续只提交三个字段；新增 `CUSTOM` 时才展示主机、端口、TLS 字段。当前后端契约已就绪，工作台 UI 的 `CUSTOM` 表单/类型属于 A01.4，不在本工作包内。
6. 需要真实联调时使用 [provider-live-check.sh](../../backend/scripts/provider-live-check.sh) 或本文 curl 样例。

## 给 Core/集成方的对齐点

- 账号身份继续使用 `mail_account.id`，不要用邮箱地址代替；Key、审批和邮箱条目仍按该 ID 或实际邮箱资源关联。
- `provider` 的四个取值是稳定枚举；`CUSTOM` 是本次新增值，前端类型需要同步。
- `preset` 与连接列是公开的非敏感元数据；`credential`、授权码、refresh token 只在服务端加密存储。
- 迁移完成前新代码不能启动查询旧表；部署顺序为：备份 → 执行对应 SQL → 启动新版本。
- Gmail OAuth 与 QQ 旧账号没有行为变更；IMAP 重绑清空游标、隔离旧消息身份是刻意行为，避免跨服务器复用旧 UID 和误操作远端邮件。
- 部署迁移以 [RUNNING_GUIDE.md](../../RUNNING_GUIDE.md#mysql-8-持久化运行) 为准；已经执行过 03 的库必须先执行 04。
