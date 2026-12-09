# I1 工作台壳层与主题令牌实施报告

对象：`dev/ui-shell` 分支上的前端壳层改造。日期 2026-12-09。后端、`frontend/src/api/client.ts`、`frontend/src/utils/sanitizeHtml.ts` 均未改动。

## 1. 结论

- 图标 rail + 三栏（范围 / 列表 / 详情）已落地。
- 亮/暗主题令牌建立，根元素 `data-theme` 切换，刷新保持。
- Core 的账号、文件夹、选中邮件由 URL 承载；刷新可恢复。
- 现有 `MailList`、`MailDetailDrawer`、`ComposeDialog`、`PreSendCheckModal` 复用，未重写业务逻辑。
- 14 条独立审查意见已在追加提交中修复，未改写历史。

## 2. 审查意见修复对照

1. **跨账号打开邮件**：`MailList` 选择事件携带 `accountId`；`MailApp.selectMail` 依次从事件、列表项、详情缓存解析账号。解析失败时清空列表并进入无账号 `/mail/core?unresolvedItem=:id` 回退态，不落到当前账号列表。
2. **详情加载失败**：请求开始即清空 detail / workspaceDetail / thread，并用递增序号只接受最新响应；嵌入模式增加本地错误态与重试按钮。
3. **入口回归**：Core 头部恢复搜索按钮，聚焦列表搜索；本地草稿入口接回壳层。高级筛选、自定义分类管理已删除死代码，登记为后续任务。
4. **测试补回**：新增归档/草稿走 workspace、AI 关闭走 listMailbox、选中账号自动展开、折叠状态持久化、跨账号事件、详情错误与竞态测试。
5. **详情监听**：同时监听 `itemId` 与 `accountId`，账号作为参数传给 store，不再写回 `currentAccountId`。
6. **选中账号展开**：初始化或路由切换后，选中账号自动展开并写回 localStorage。
7. **rail 角标**：只显示待审批数量，不再使用邮件未读数。
8. **accent 按钮**：写信「发送」、详情回复「发送」、「批准并发送」统一为 accent 实心按钮。
9. **store 色值**：删除 `#8b5cf6`、`#4f46e5` 等硬编码，标准文件夹不再带颜色。
10. **图标**：邮箱树折叠箭头改为 Lucide `ChevronRight`，详情标签移除按钮改为 Lucide `X`。
11. **状态区分**：邮箱树、列表、详情分别处理 loading / empty / error，不叠加空态；空态提供主操作。
12. **账号选中态**：补 `.account-row.selected` 样式。
13. **重试**：文件夹加载失败清空 `lastLoadedScope`；再次点击同一文件夹会重新加载。
14. **报告**：本文件。

## 3. 改动文件

### 新增

- `frontend/src/theme.ts`
- `frontend/src/components/AppRail.vue`
- `frontend/src/components/MailboxTree.vue`
- `frontend/src/components/SpacePlaceholder.vue`
- `frontend/src/__tests__/MailboxTree.spec.ts`
- `frontend/src/__tests__/theme.spec.ts`
- `docs/report/I1-ui-shell.md`

### 主要修改

- `frontend/src/styles.css`：语义 token、Element Plus 主色/圆角覆盖、滚动条与焦点。
- `frontend/src/main.ts`：启动前应用主题。
- `frontend/src/router.ts`：`/mail/core/:accountId?/:folder?/:itemId?` 与三个占位空间路由。
- `frontend/src/pages/MailApp.vue`：rail + 三栏、路由规范化、账号加载、搜索/草稿入口、Gmail 回跳。
- `frontend/src/stores/mailStore.ts`：账号范围加载、详情账号参数、删除高级筛选与分类管理死代码。
- `frontend/src/components/MailList.vue`：移除本地选中和合并收件箱下拉，事件携带账号，搜索与状态分层。
- `frontend/src/components/MailDetailDrawer.vue`：嵌入式模式、请求序号、错误重试、账号参数、Lucide 图标。
- 其余组件：`AccessControlDialog`、`ComposeDialog`、`DailyBriefingCard`、`GlobalAgentDrawer`、`HelpDialog`、`ImapSmtpConnectForm`、`MailAccountsDialog`、`NativeMailboxDialog`、`PreSendCheckModal`、`SettingsDialog`、`LoginPage`、`RegisterPage` 统一 token 与图标。
- 测试与浏览器回归：`WorkspaceAccountRegression.spec.ts`、`mailStore.spec.ts`、`e2e/mock-api.mjs`、`e2e/browser-smoke.mjs`、`e2e/README.md`、`vite.config.ts`、`package.json`、`package-lock.json`、`.gitignore`。

### 删除

- `frontend/src/components/Sidebar.vue`
- `frontend/src/components/TopBar.vue`
- `frontend/src/__tests__/SidebarFolders.spec.ts`（旧结构 spec，由新测试替代）

## 4. 验收命令与结果

### 构建

```powershell
$env:TEMP = 'frontend/.tmp'; $env:TMP = 'frontend/.tmp'
npm run build
```

通过。关键输出：

```text
✓ 3270 modules transformed.
dist/index.html                         0.56 kB
dist/assets/index-BpcYkLbz.css        430.44 kB
dist/assets/vue-vendor-B5cvLSfl.js    153.85 kB
dist/assets/index-D7oZtuzi.js         179.50 kB
dist/assets/element-plus-VjgZcLuK.js  921.05 kB
✓ built in 17.52s
```

仅有 chunk 体积提示和 `@vueuse/core` PURE 注释警告，不影响构建。Windows 下需将 `TEMP/TMP` 指向工作区，规避系统临时目录删除权限问题。

### 单元测试

```powershell
npm run test
```

```text
Test Files  10 passed (10)
Tests       65 passed (65)
```

覆盖主题持久化、邮箱树折叠/展开、跨账号选择事件、账号范围加载、归档/草稿 workspace、基础模式 listMailbox、详情错误与竞态、原列表分页与回复账号来源。

### 浏览器回归

```powershell
$env:E2E_CHROMIUM_EXECUTABLE='C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$env:E2E_APP_PORT='5183'
$env:E2E_MOCK_PORT='8082'
npm run test:e2e
```

```text
PASS loads workbench rail and mailbox scope
PASS switches between rail spaces
PASS selects a folder, opens a mail and reads it
PASS restores folder and selected mail after reload
PASS switches and persists the dark theme
PASS opens account dialog and lists sources
PASS tests custom IMAP/SMTP connection
PASS connects custom IMAP/SMTP, syncs and refreshes account list
PASS restores the legacy PROJECT reconnect form and payload
PASS closes account dialog
PASS issues a second key with direct-send permission
PASS shows and approves a concrete pending mail
PASS closes access dialog
PASS creates a native mailbox without third-party binding
PASS rejects a mismatched delete confirmation
PASS permanently deletes with exact address and shows result
PASS all browser smoke assertions
E2E PASS
```

### 写死色值 / 图标自查

```powershell
Get-ChildItem -Recurse -File frontend/src -Include *.vue |
  Select-String -Pattern '#[0-9a-fA-F]{3,8}\b|rgba?\(' -AllMatches
```

结果：`NO_HARDCODED_COLORS_IN_VUE`

```powershell
Get-ChildItem -Recurse -File frontend/src -Include *.vue |
  Select-String -Pattern 'linear-gradient|#4f46e5|#7c3aed|#8b5cf6|#6366f1|#4338ca|#312e81|#5b21b6'
```

结果：`NO_PURPLE_OR_GRADIENT_IN_VUE`

```powershell
Get-ChildItem -Recurse -File frontend/src -Include *.vue |
  Select-String -Pattern '[\uD83C-\uDBFF][\uDC00-\uDFFF]|[\u2600-\u27BF]'
```

结果：`NO_EMOJI_ICONS_IN_VUE`

```powershell
Get-ChildItem -Recurse -File frontend/src/stores -Include *.ts |
  Select-String -Pattern '#[0-9a-fA-F]{3,8}\b|rgba?\('
```

结果：`NO_HARDCODED_COLORS_IN_STORES`

```powershell
Get-ChildItem -Recurse -File frontend/src -Include *.vue,*.ts |
  Select-String -Pattern 'advancedFilters|hasActiveFilters|addLabel|editLabel|deleteLabel'
```

结果：`NO_ADVANCED_FILTER_OR_LABEL_MANAGEMENT_DEAD_CODE`

## 5. 路由与组件契约

### 路由

- `/mail` → `/mail/core`
- `/mail/core/:accountId?/:folder?/:itemId?`
  - `folder`：`INBOX`、`DRAFTS`、`SENT`、`TRASH`、`JUNK`、`ARCHIVE`
  - 无账号回退态：`/mail/core?unresolvedItem=:itemId`
- `/mail/agent-mail`
- `/mail/bots`
- `/mail/notifications`

### 组件 props / events

- `AppRail`
  - props：`activeSpace`、`pendingCount?`
  - emits：`settingsClick`、`helpClick`
- `MailboxTree`
  - props：`accounts`、`selectedAccountId?`、`selectedFolder`、`loading?`、`error?`
  - emits：`selectFolder(accountId, folder)`、`composeClick`、`draftClick`、`searchClick`、`accountsClick`、`nativeClick`、`accessClick`、`globalAgentClick`、`retryAccountsClick`
- `MailList`
  - props：`selectedItemId?`
  - emits：`selectMail(itemId, accountId?)`
  - expose：`focusSearch()`
- `MailDetailDrawer`
  - props：`itemId?`、`accountId?`、`embedded?`
  - emits：`close`、`openSettings`
- `SpacePlaceholder`
  - props：`space: 'agent-mail' | 'bots' | 'notifications'`

### store

- `currentAccountId`
- `loadScopedMailbox(accountId, folder, page?, pageSize?)`
- `selectMailboxScope(accountId, folder, page?)`
- `refreshToPage(page)`
- `clearMailboxView()`

### 主题

- `initTheme()`、`useTheme()`、`setThemeMode()`、`cycleThemeMode()`
- localStorage key：`smartmail_theme`
- 根标记：`<html data-theme="light|dark">`

## 6. 已知遗留与后续任务

1. **高级筛选**：本轮不做，相关状态、事件和监听已从 store / 列表删除；后续若恢复，需要独立搜索面板与测试。
2. **自定义分类管理**：本轮不做，创建/编辑/删除分类的死代码已删除；详情内给已有分类打标签仍保留，分类树入口待后续任务。
3. **账号 × 文件夹树接口**：仍缺失。左栏当前只呈现账号 + 六个标准文件夹，没有按账号未读数、其他文件夹和自定义文件夹。
4. **通知条目流 / Bot 会话存储**：未接入；通知角标当前只显示待审批数，Agent Mail、Bots、通知为占位页。
5. **设置**：复用现有 `SettingsDialog`，未新建设置占位页或标签页内容。
6. **构建体积**：Element Plus 单 chunk 仍超过 500 kB，属既有依赖体积提示。
7. **Lucide 包**：按任务约束使用 `lucide-vue-next`，npm 提示该包已废弃，后续可评估迁移 `@lucide/vue`。
