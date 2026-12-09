# 工作台第 22/23 项视觉证据

对象：`Si-xiyu/final-visual-evidence`（基线 `dd85d8c`）。本记录只补验收清单第 22、23 项与证据脚本，不改信息架构，不重做组件样式，不修改 Agent Mail、通知空间的活跃功能文件，也不编辑 Lead 的[验收记录](workspace-redesign-acceptance.md)。

## 1. 结论

- 第 22 项：`frontend/src` 的 `.vue` 文件无写死色值、无渐变、无遗留紫色、无 emoji 图标；主操作按钮均为 6–8px 圆角，不是胶囊。
- 第 23 项：本次确认的修复范围——Bots 空间的选中底色与头像、rail 的待审批角标、邮箱树未读计数、AI 简报卡片——已改回背景/文字语义变量。剩余强调色用量在第 4 节按文件列出，其中 Agent Mail、通知空间按任务约束未改。
- 证据脚本 `frontend/e2e/workspace-acceptance.mjs` 新增源码级 DENY、浏览器计算样式 DENY、真实 `READ_FORBIDDEN` 拒绝，以及可选的连接失败探测。

## 2. 颜色改动

| 位置 | 改动 |
| --- | --- |
| `BotListPanel.vue` | 选中 Bot 行 `accent-soft` → `bg-hover`；选中头像 `accent`/`accent-contrast` → `bg-surface`/`text-primary`；重试文字 `accent` → `text-primary` 加下划线；加载环 `accent` → `text-tertiary` |
| `BotSessionList.vue` | 选中会话行 `accent-soft` → `bg-hover`；重试文字与加载环同上 |
| `BotConversation.vue` | 发送中的用户气泡 `accent`/`accent-contrast` → `bg-subtle`/`text-primary`；加载环同上。发送按钮与「开始新对话」主操作仍保留强调色 |
| `BotMessageBubble.vue` | 用户气泡改 `bg-subtle`/`text-primary`；消息内链接改 `text-primary` 下划线，不再使用强调色 |
| `AppRail.vue` | 待审批计数角标 `accent`/`accent-contrast` → `text-secondary`/`bg-surface` |
| `MailboxTree.vue` | 未读计数 `accent-soft`/`accent` → `bg-subtle`/`text-secondary` |
| `DailyBriefingCard.vue` | 卡片边框、摘要 chip、展开区上边线、待办 hover 的 `accent-soft`/`accent` → `border`/`bg-subtle`/`bg-hover`，回到视觉语言要求的中性 AI 卡片 |

主操作「发送」「批准并发送」「开始新对话」和 `:focus-visible` 焦点环、列表未读圆点仍使用 `--accent`，符合 `docs/design/visual-language.md` 第 2、6 节。

## 3. 命令与结果

组件测试：

```powershell
cd frontend
npm run test
```

```text
Test Files  16 passed (16)
Tests       102 passed (102)
```

生产构建：

```powershell
$env:TMP=(Resolve-Path .tmp).Path; $env:TEMP=$env:TMP
npm run build
```

```text
✓ 3315 modules transformed.
✓ built in 17.19s
```

仍只有 `@vueuse/core` PURE 注释与 Element Plus 分块体积提示，与本次改动无关。

真实服务验收（只连接既有 `127.0.0.1:5187` 与 `127.0.0.1:8255`，未启动或重启服务）：

```powershell
$env:SMAIL_ACCEPTANCE_URL='http://127.0.0.1:5187'
$env:SMAIL_ACCEPTANCE_SMTP_PORT='8255'
$env:SMAIL_ACCEPTANCE_CONNECTION_FAILURE='1'
$env:SMAIL_ACCEPTANCE_RUNTIME_VISUAL='0'
node e2e/workspace-acceptance.mjs
```

通过。关键输出：

```text
Visual source: item 22 and fixed-scope item 23 passed; remaining accent usages: ...
Core: rail, mailbox tree, detail restoration, and attachment download passed
Bots: real reply, URL restoration, and read-only run filter passed
Settings: six tabs, light and dark persistence, and system preference passed
Native mailbox: create, reject mismatched address, delete, and recreate passed
Core: local SMTP, native synchronization, and persisted unread update passed
Agent Mail: native messages from two addresses and thread details passed
Mail Key: real READ_FORBIDDEN DENY returned 403 and the key was revoked
Connection failure probe: IMAP and SMTP failure reported without creating an account
Notifications and Mail Key: issue, reject, approve for loopback delivery, and revoke passed
```

`SMAIL_ACCEPTANCE_RUNTIME_VISUAL=0` 的原因：本次运行的 5187 由合并前源码提供，实测其样式模块仍是旧值（`DailyBriefingCard` 的 `.briefing-card` 为 `var(--accent-soft)`，Bots 选中行为 `accent-soft`），因此在浏览器运行态会正确命中旧样式而失败。默认不设该变量时，浏览器 DENY 会强制执行；把本分支合入 5187 所服务的工作树后需去掉该变量复跑。源码级 DENY 在本次运行中始终执行并通过，能覆盖本分支的改动。

`SMAIL_ACCEPTANCE_CLEAN_DB=1` 可要求 Agent Mail 起始为空；共享演示库已有历史原生邮箱时，本次运行打印说明并跳过空状态断言（组件测试仍覆盖空状态）。

## 4. 剩余视觉发现

以下强调色用量不属于主操作、焦点或未读点，按任务约束本次未全部改动。行号为当前文件位置。

| 文件 | 行 | 说明 |
| --- | --- | --- |
| `components/AccessControlDialog.vue` | 688、707、726 | 状态 chip 的 `accent-soft` 底色；644 的批准主操作保留 |
| `components/ComposeDialog.vue` | 602、620、692、798 | 提示条与标签的 `accent-soft`；845 的发送主操作保留 |
| `components/GlobalAgentDrawer.vue` | 241、357 | 助手卡片底色与引用 hover 描边 |
| `components/ImapSmtpConnectForm.vue` | 332 | 提示区 `accent-soft` |
| `components/MailAccountsDialog.vue` | 246 | 「原生」标签 `accent-soft` |
| `components/MailDetailDrawer.vue` | 909、985、1204、1326 | 头像、状态 pill、润色开关、操作卡片的 `accent-soft`；1192 的发送主操作保留 |
| `components/NativeMailboxDialog.vue` | 328 | 代次标签 `accent-soft` |
| `components/PreSendCheckModal.vue` | 130 | 检查提示 `accent-soft` |
| `components/SettingsDialog.vue` | 590 | 设置提示 `accent-soft` |
| `pages/LoginPage.vue` | 198 | 登录页标记底色 `accent-soft` |
| `views/agent-mail/AgentMailEmptyState.vue` | 69 | 空状态图标底 `accent-soft`（Agent Mail 活跃文件，未改） |
| `views/agent-mail/AgentMailSidebar.vue` | 260、351、360 | 侧栏底色、计数与角标（同上，未改） |
| `views/notifications/NotificationDetail.vue` | 327 | 详情提示 `accent-soft`（通知活跃文件，未改） |
| `views/notifications/NotificationList.vue` | 332 | 列表提示 `accent-soft`（同上，未改） |
| `views/notifications/NotificationsSidebar.vue` | 160 | 通知未读角标（同上，未改） |

另有 `frontend/src/api/client.ts:721` 的 `createCategory` 默认色 `#667eea`：分类入口已从前端移除，该包装函数保留为后续接口，不在组件渲染路径，记为遗留死代码。

## 5. 证据脚本新增

`frontend/e2e/workspace-acceptance.mjs`：

- `auditVisualSource()`：遍历 `frontend/src` 的 `.vue`/`.ts`，用 DENY 断言第 22 项；对本次修复范围逐个规则检查强调色只出现在允许的选择器里，并打印其他文件的剩余用量。
- `denyVisualViolations()` / `denyForbiddenControls()`：在浏览器内按计算样式检查 rail、Core 列表、Bots 空间的强调色、渐变、遗留紫色、emoji 图标和胶囊主按钮。
- 实际拒绝：为临时原生邮箱签发 `readAllowed=false` 的 Key，调用 Agent 读取接口，断言 403 且响应含 `READ_FORBIDDEN`/权限原因，再撤销该 Key。
- 可选 `SMAIL_ACCEPTANCE_CONNECTION_FAILURE=1`：向不可达的 IMAP/SMTP 端口做连接测试，断言两侧失败且不创建账号。
- 为在共享演示库上可重复运行：显式展开 `demo-qq@qq.com` 并点进收件箱，不再依赖首次挂载时的默认选中账号；Agent Mail 空状态按 `SMAIL_ACCEPTANCE_CLEAN_DB` 决定是否强制。

未加入多地址翻页：`mergeInbox.ts` 明确 All 视图只合并各地址收件箱第 1 页，造多页数据会向共享库写入大量临时邮件，留待隔离环境单独执行。

## 6. 环境与约束

- 未启动、重启或停止任何服务；未操作其他数据库。
- 脚本在现有演示库上创建了临时原生邮箱、Bots 会话与 Key，并已撤销测试 Key；原生邮箱遵循脚本原有行为未自动清理。
- 未 push，未合并 `main`。提交按颜色修复、证据脚本、记录三段拆分。
