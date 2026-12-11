# MCP 与触发 Hook 演示

前置条件：

- Core 已用 dev profile 启动（默认 `127.0.0.1:8080`，`demo@smartmail.local / Password123!`）；
- Core 启动时设置 `SMARTMAIL_AGENT_KEY_STUB_ENABLED=false`，否则 A04 发信校验会走 stub、不认真实 Key；
- SMail Server 已启动，Core 配好 `SMARTMAIL_NATIVE_SERVER_BASE_URL`、`SMARTMAIL_NATIVE_SERVER_TOKEN`、`SMARTMAIL_NATIVE_MAIL_DOMAIN`；
- Python Agent 插件在 Core 的 `agent-base-url`（默认 `127.0.0.1:8000`）上运行，用于给内置 Bot 一个真实回复。

## 本地 Core + 云端 Server + dsh

课堂演示用这个脚本：它按架构图把 Core 放在客户端本机，云端只跑 SMail Server。

```powershell
powershell -NoProfile -File scripts/demo/local-mcp-demo.ps1 `
  -SshTarget root@<server-ip> -Domain example.com -SmtpHost mail.example.com
```

它会：开 SSH 隧道到 Server 的 8090 → 以 sqlite profile 启动本地 Core → 创建原生邮箱和
`APPROVAL_REQUIRED` Key → 从本机向公网 25 投一封真实邮件 → 同步 → 用 `dsh headless`
通过 MCP 读信并汇报。

前提：`java`、`node`、`dsh`、`ssh` 可用；`dsh headless` 只认 `DEEPSEEK_API_KEY`，不读桌面端
登录态，脚本会先读环境变量，再尝试 `~/.dsh/.credentials.yaml`。

已有 Core 在跑、只想跑后半段时：

```powershell
powershell -NoProfile -File scripts/demo/local-mcp-demo.ps1 -ExistingCoreUrl http://127.0.0.1:8282
```

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `-SshTarget` | `root@124.71.82.20` | 云端 Server 的 SSH 目标 |
| `-SshKey` | `~/.ssh/smail_demo` | SSH 私钥 |
| `-SshRemoteEnv` | `/etc/smail/server.env` | 读 `SMARTMAIL_NATIVE_SERVER_TOKEN` 的文件 |
| `-ServerToken` | 空 | 直接传入 token，跳过 SSH 读取 |
| `-Domain` / `-SmtpHost` | `9178smail.top` / `mail.9178smail.top` | 原生邮箱域名与入站 SMTP |
| `-CorePort` | `8280` | 本地 Core 端口 |
| `-ExistingCoreUrl` | 空 | 非空时不再启动 Core，直接复用 |

## 一键演示

```powershell
powershell -NoProfile -File scripts/demo/run-demo.ps1
```

脚本会：

1. 登录 demo 账户；
2. 创建一个原生邮箱并签发 `APPROVAL_REQUIRED` 的 Agent Key；
3. 创建两个收信触发器：一个唤醒内置 Bot，一个 POST 到本地外部 Agent；
4. 启动 `local-agent.mjs`（验签 + 用 Key 调 MCP 读信 + 自动回一封待审批邮件）；
5. 向原生邮箱投递 SMTP 邮件并同步；
6. 打印 Bot run 会话、触发器状态、MCP 工具输出和外部 Agent 日志。

参数：

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `-CoreUrl` | `http://127.0.0.1:8080` | Core 地址 |
| `-SmtpHost` / `-SmtpPort` | `127.0.0.1` / `2525` | SMail Server 入站 SMTP |
| `-NativeDomain` | `smail.local` | 原生邮箱域名 |
| `-LocalAgentPort` | `8799` | 本地外部 Agent 监听端口 |

## 单独使用

```bash
# 只做 MCP 握手、tools/list、读信
SMAIL_MCP_URL=http://127.0.0.1:8080/mcp SMK=smk_xxx node scripts/demo/mcp-client.mjs

# 调用单个工具
SMK=smk_xxx node scripts/demo/mcp-client.mjs call smail_search_messages '{"keyword":"budget"}'

# 只启动本地外部 Agent（已有一个 WEBHOOK 触发器指向 :8799/hook）
SMK=smk_xxx SM_WEBHOOK_SECRET=whsec_xxx node scripts/demo/local-agent.mjs
```

Windows PowerShell 用 `$env:SMK = "smk_xxx"` 设置环境变量。

## 观察点

- `POST /mcp` 的 `initialize` / `tools/list` / `tools/call` 都由真实 Core 处理，不是 mock；
- Bot 侧出现 `kind=run` 会话，用户消息包含发件人和主题，助手消息来自 Python Agent（插件不可用时显示规则回退或失败原因）；
- Webhook 侧收到 `X-SMail-Signature`，验签失败会返回 401；
- 外部 Agent 用同一把 Key 通过 MCP 读到刚投递的邮件，并可发起 `APPROVAL_REQUIRED` 回信（状态 `PENDING`，不直接发出）；
- 触发器列表的 `lastStatus` / `lastSessionId` 可直接证明触发链路。
