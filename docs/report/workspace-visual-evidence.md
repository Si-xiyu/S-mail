# 工作台第 22/23 项视觉证据

对象：`Si-xiyu/final-visual-evidence`（基线 `dd85d8c`）。本记录补验收清单第 22、23 项与证据脚本，不改信息架构，不重做组件样式，也不编辑 Lead 的[验收记录](workspace-redesign-acceptance.md)。

## 1. 结论

- 第 22 项：`frontend/src` 的 `.vue` 文件无写死色值、无渐变、无遗留紫色、无 emoji 图标；主操作按钮均为 6–8px 圆角，不是胶囊。
- 第 23 项：实际渲染面的非主操作强调色已全部改为背景/文字语义变量，覆盖 Bots、rail、邮箱树、AI 简报、撰写、邮件详情、设置、登录、Agent Mail 与通知。规范定义的未读圆点、发送/批准主操作、`:focus-visible` 焦点和选中灰底保持不变。
- 与通知迁移修复的重叠已按协调意见处理：`views/notifications/NotificationList.vue:332` 的 `tone-info` 已改中性色；通知工作树只改跨方言迁移与说明，不再写该文件，集成时由 Lead 核对冲突。

## 2. 本轮颜色改动

| 位置 | 改动 |
| --- | --- |
| `AccessControlDialog.vue` | 标签与执行/提交中状态 chip 的 `accent-soft` → `bg-subtle`/`bg-hover` + `text-secondary`；危险计数角标文字 `accent-contrast` → `bg-surface`；批准按钮保留强调色 |
| `ComposeDialog.vue` | AI 写作触发、AI 面板边线、选中选项 chip、上传进度轨道 → `bg-subtle`/`bg-hover`/`border`；发送按钮保留强调色 |
| `ImapSmtpConnectForm.vue` | 选中预设 chip 的 `accent-soft` → `bg-hover` |
| `MailAccountsDialog.vue` | 「原生」标签 `accent-soft` → `bg-subtle`/`text-secondary` |
| `MailDetailDrawer.vue` | 头像、状态 pill、润色开关、AI 操作卡片 → `bg-subtle`/`bg-hover`；重新分析按钮 `accent-strong` → `text-primary`；回复发送按钮保留强调色 |
| `NativeMailboxDialog.vue` | 代次标签 `accent-soft` → `bg-subtle`/`text-secondary` |
| `PreSendCheckModal.vue` | 引擎徽标 `accent-soft` → `bg-subtle`/`text-secondary` |
| `SettingsDialog.vue` | 选中预设 chip 的 `accent-soft` → `bg-hover` |
| `LoginPage.vue` | 演示账号按钮 `accent-soft` → `bg-subtle` |
| `AgentMailEmptyState.vue` | 空状态圆形标记 `accent-soft` → `bg-subtle`/`text-secondary`；创建主操作保留强调色 |
| `AgentMailSidebar.vue` | All 标记与计数角标 `accent-soft`/`accent` → `bg-subtle`/`bg-hover` + `text-secondary`/`text-primary` |
| `NotificationDetail.vue` | 信息状态 chip `accent-soft` → `bg-hover`/`text-secondary`；批准主操作保留强调色 |
| `NotificationList.vue` | 信息状态 chip `accent-soft` → `bg-hover`/`text-secondary`（协调后修改） |
| `NotificationsSidebar.vue` | 通知计数角标 `accent`/`accent-contrast` → `text-secondary`/`bg-surface` |

上一轮已改的 Bots 选中底色与头像、用户气泡、rail 待审批角标、邮箱树未读计数与 AI 简报保持有效，细节见提交 `1aac77c`。

## 3. 证据与检查

组件测试与构建（本轮所有颜色改动后重跑）：

```text
Test Files  16 passed (16)
Tests       102 passed (102)
✓ 3315 modules transformed.
✓ built in 20.71s
```

源码级视觉 DENY（不需要浏览器，可在服务未启动时留证据）：

```powershell
$env:SMAIL_ACCEPTANCE_SOURCE_ONLY='1'
node e2e/workspace-acceptance.mjs
```

```text
Visual source: item 22 and fixed-scope item 23 passed; remaining accent usages: none
Visual source audit completed; browser acceptance skipped by SMAIL_ACCEPTANCE_SOURCE_ONLY=1
```

本轮没有真实服务可跑：`127.0.0.1:5187` 与 `8255` 在开始时均未监听，未启动任何服务。脚本的浏览器部分仍需在合并后的工作树上执行；源码审计已覆盖本分支改动。

## 4. 剩余视觉发现

| 文件 | 行 | 状态 |
| --- | --- | --- |
| `components/GlobalAgentDrawer.vue` | 241、357 | 旧全局助手抽屉，全仓库已无引用，不属于实际渲染面；未改，证据脚本按死代码排除 |
| `frontend/src/api/client.ts` | 721 | `createCategory` 默认色 `#667eea`，分类入口已移除，属遗留死代码，不在组件渲染路径 |

`NotificationList.vue` 原来的 `tone-info` 强调色已按协调意见改掉，源码 DENY 的剩余用量为零。

## 5. 证据脚本新增

`frontend/e2e/workspace-acceptance.mjs`：

- `auditVisualSource()`：遍历 `frontend/src` 的 `.vue`/`.ts`，DENY 第 22 项；对实际渲染面逐个规则检查强调色只出现在允许的选择器里，并打印剩余用量。死代码 `GlobalAgentDrawer.vue` 从强调色统计中排除。
- `denyVisualViolations()` / `denyForbiddenControls()`：在浏览器内按计算样式检查 rail、Core 列表、Bots 空间的强调色、渐变、遗留紫色、emoji 图标和胶囊主按钮。
- 实际拒绝：为临时原生邮箱签发 `readAllowed=false` 的 Key，调用 Agent 读取接口，断言 403 且响应含 `READ_FORBIDDEN`/权限原因，再撤销该 Key。
- 可选 `SMAIL_ACCEPTANCE_CONNECTION_FAILURE=1`：向不可达的 IMAP/SMTP 端口做连接测试，断言两侧失败且不创建账号。
- `SMAIL_ACCEPTANCE_SOURCE_ONLY=1`：只跑源码 DENY，不启动浏览器。
- 聚合分页：脚本探测 `/api/v1/mailbox/agent-inbox`；存在时向临时原生邮箱经 8255 环回 SMTP 投递 21 封邮件并同步，先断言 API 第 1、2 页各 20/≥1 条、`total` 覆盖 21 封且两页 `itemId` 不重叠，再在 All 视图点「下一页 / 上一页」复核 `1–20 / N` 与 `21–…`，并断言两页主题不重复、21 封全部出现。接口不存在时打印跳过，因此可在聚合 API 合入后直接运行。
- 为在共享演示库上可重复运行：显式展开 `demo-qq@qq.com` 并点进收件箱，不再依赖首次挂载的默认选中账号；Agent Mail 空状态按 `SMAIL_ACCEPTANCE_CLEAN_DB` 决定是否强制。
- 修掉了 `frontend/e2e/README.md` 末尾多余空行，现为单行换行结尾。

## 6. 环境与约束

- 本轮未启动、重启或停止任何服务；5187/8255 在开始时已停止，因此未跑浏览器部分。
- 分页造数会写入共享库，脚本按任务说明面向隔离 Core 演示库与 8255 环回 SMTP 使用。
- 未 push，未合并 `main`。提交按颜色修复、证据脚本与记录拆分。
