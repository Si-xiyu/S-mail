# 浏览器回归（API 替身）

后端 A01.3 / A03 / A04 / A05 尚未合入时，用 API 替身验证真实浏览器交互。替身只实现前端已约定的接口，不代表后端实现。

## 运行

```bash
cd frontend
npm ci
npm run test:e2e
```

`e2e/run.mjs` 会启动：

- `e2e/mock-api.mjs`：`127.0.0.1:8081`，内存中的账号、邮件、Key、审批和原生邮箱。
- Vite：`127.0.0.1:5173`，代理到替身。
- Playwright：默认使用本机 Google Chrome（`channel=chrome`）；没有 Chrome 时可设置 `E2E_CHROMIUM_EXECUTABLE` 指向 Edge/Chromium 可执行文件。

产物在 `e2e/.artifacts/`（请求日志和失败截图），已加入 `.gitignore`。

## 覆盖

工作台壳层（rail 切换空间、Core 选文件夹→打开邮件→阅读、刷新恢复、亮暗主题持久化），以及账号弹窗、QQ/自定义 IMAP 表单、连接测试、连接后同步、旧 PROJECT 重连、Key 签发、审批明细与批准、原生邮箱创建、地址不一致拒绝、完整地址确认删除及结果展示。

后端合入后，保留该用例作为前端回归，并把 `VITE_API_TARGET` 指向真实 Spring Boot，按 `docs/design/unified-inbox.md` 的清单补真实 Gmail、QQ、通用 IMAP/SMTP 和公网投递证据。

## 真实服务终验

使用干净的本机演示库与原生邮箱 Server 测试库。Core 开启演示数据并设置 `SMARTMAIL_AGENT_KEY_STUB_ENABLED=false`，连接本机 Python Agent 和原生邮箱 Server。原生 SMTP 仅绑定 `127.0.0.1`，出站 relay 也指向该监听端口，审批测试的收件人是脚本创建的临时原生邮箱。脚本会创建、删除邮箱并签发、撤销测试 Key，请使用隔离环境。

Windows 从 `frontend` 下运行。

```powershell
New-Item -ItemType Directory -Force .tmp | Out-Null
$env:TMP = (Resolve-Path .tmp).Path
$env:TEMP = $env:TMP
$env:SMAIL_ACCEPTANCE_URL = 'http://127.0.0.1:5187'
$env:SMAIL_ACCEPTANCE_SMTP_PORT = '8255'
node e2e/workspace-acceptance.mjs
```

脚本使用本机 Microsoft Edge。截图保存在 `e2e/.artifacts/workspace-acceptance/`。完整服务参数和待授权场景见[验收记录](../../docs/report/workspace-redesign-acceptance.md)。

## 视觉与访问审计

`workspace-acceptance.mjs` 在连接真实服务前先跑源码级 DENY 检查，并可在浏览器内复核计算样式：

- 第 22 项：`.vue` 内无写死色值、无渐变、无遗留紫色、无 emoji 图标、无胶囊主按钮。
- 第 23 项：实际渲染面（Bots、rail、邮箱树、AI 简报、撰写/详情/设置/登录、Agent Mail 与通知详情）只允许「发送/批准」类主操作、焦点和未读点使用强调色。其余文件的强调色用量会打印为剩余发现，不隐藏。
- 浏览器内对 rail、Core 列表和 Bots 空间做计算样式 DENY；正在服务的应用必须已包含本分支改动，否则会命中旧样式。若当前端口服务的是合并前源码，可设 `SMAIL_ACCEPTANCE_RUNTIME_VISUAL=0` 只跑源码审计，合并后去掉该变量复跑。
- 访问审计：签发 `readAllowed=false` 的 Key 后调用读取接口，要求真实返回 403（`READ_FORBIDDEN`）并撤销该 Key。
- 可选 `SMAIL_ACCEPTANCE_CONNECTION_FAILURE=1`：仅验证 `/mail-accounts/test` 对不可达的 IMAP/SMTP 返回失败且不创建账号。这不等于 sync_error 通知；真实连接失败由 Lead 单独触发验证。通知 API 存在时，脚本还会断言该测试地址不会出现在 connection-failure 事件里。
- `SMAIL_ACCEPTANCE_SOURCE_ONLY=1`：只跑源码级 DENY，不启动浏览器；没有可用的 5187/8255 时用它留证据。
- `SMAIL_ACCEPTANCE_CLEAN_DB=1`：要求 Agent Mail 起始为空。共享演示库已有原生邮箱时默认跳过该空状态断言并打印说明。

服务端聚合分页合入后，脚本向临时原生邮箱投递 21 封邮件，先验证 `/api/v1/mailbox/agent-inbox` 的第 1、2 页不重叠，再在 All 视图点「下一页 / 上一页」复核 `1–20 / N` 与 `21–…`；未检测到聚合接口时打印跳过。造数会写入共享库，建议使用隔离 Core 演示库和 8255 环回 SMTP。

## 通知 API 合入后的复验

`/api/v1/notifications/events` 存在时，脚本沿用已真实触发的 `READ_FORBIDDEN` 403：

- 在「安全与访问」按 Key 短 ID 找到该用户的拒绝条目，验证「读取列表」与未读状态，依次点「标为已读」「标为已处理」，刷新后仍显示已处理且不再有操作按钮。
- 切到「Key 即将过期」，断言列表与详情都显示「数据源尚未接入」占位。
- 打开旧的「Key 与发信审批」对话框，断言只保留状态与详情，没有批准/驳回动作，并有「前往通知空间处理审批」链接。
- 事件 API 返回 404（未合入或未启用）时打印 `Notifications: event API is not in this build; ... skipped`，明确跳过而不是静默通过。

## Key 绑定内置 Bot 的归因复验

发出 Key 时显式绑定内置 Bot 的改动（`71f5508`）合入后，脚本在设置里签发一把 `readAllowed=true`、`sendPolicy=FORBIDDEN`、`botId=builtin-assistant` 的只读 Key，并复用脚本经 8255 环回 SMTP 真实收到并同步的原生邮件：

- 用该 Key `GET` 邮件详情，断言 `/mailbox/items/{itemId}/key-attribution` 出现 `READ_DETAIL` 条目，`bot` 为 `SMail 助手`，`maskedKey` 为服务端截断的前 8 位加 `...`。
- 在 Agent Mail 邮件头断言 `.key-usage-chip.is-bot` 同时显示「SMail 助手」、掩码 Key 和「读取邮件详情」，且不包含完整 Key。
- 最后从设置撤销该 Key，并断言 `/api/v1/agent-api/key` 返回 401。

旧服务缺少绑定字段或 UI 选择器时打印明确跳过；设 `SMAIL_ACCEPTANCE_REQUIRE_BOT_BINDING=1` 可强制最终验收，字段或断言缺失即失败。
