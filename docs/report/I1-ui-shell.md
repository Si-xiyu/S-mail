# I1 工作台壳层与主题令牌实施报告

对象：`dev/ui-shell` 分支上的前端壳层改造。日期 2026-12-09。后端与 `frontend/src/utils/sanitizeHtml.ts` 未改动；`frontend/src/api/client.ts` 未改，其中分类创建/更新/删除包装函数保留为后续任务接口，但 store 与界面调用已移除。

## 1. 结论

- 图标 rail + 三栏（范围 / 列表 / 详情）已落地。
- 亮/暗主题令牌建立，根元素 `data-theme` 切换，刷新保持。
- Core 的账号、文件夹、选中邮件由 URL 承载；刷新可恢复。
- 现有 `MailList`、`MailDetailDrawer`、`ComposeDialog`、`PreSendCheckModal` 复用，未重写业务逻辑。
- 第二轮复审后，以下行为已按实际实现验证；本文不对两轮意见作“全部关闭”的整体结论。

## 2. 第二轮复审后的实际行为

1. **简报 / 全局助手入口**：只携带 `itemId` 时，先通过 `getMailDetailByItem(itemId)` 查询详情并校验 `accountId` 是否在当前账号列表，再进入 `/mail/core/:accountId/:folder/:itemId`；查询失败或账号不存在才进入无账号回退态。
2. **回退态隔离**：`/mail/core?unresolvedItem=:id` 下轮询、新邮件通知和手动同步跳过列表刷新，列表保持清空，路由 query 不被覆盖。用户重新选择文件夹后才恢复加载。
3. **详情请求隔离**：详情、工作区详情和线程请求不再写共享 `error` / `isLoading`；抽屉按请求序号只接受最新响应，并维护自己的 `loading` / `loadError`。A 迟到失败不会影响 B，也不会改动列表错误或列表数据。
4. **列表重试**：错误面板的「重试」由 `MailApp` 按当前路由的账号与文件夹重新调用 `selectMailboxScope`，不使用 store 的 `currentLabel`；跨账号切换失败后点击重试会重放新账号范围。
5. **基础模式壳层**：`aiEnabled=false` 时，壳层的 `selectMailboxScope` 走基础 `searchMailbox`，并携带正确 `accountId` 与 `folder`。
6. **分类接口**：`api/client.ts` 的 `createCategory/updateCategory/deleteCategory` 包装保留为后续任务接口；store 的创建/编辑/删除调用和界面入口已删除，报告与代码一致。
7. **回归覆盖**：新增简报、助手、轮询三条 `MailApp` 路由级测试；新增列表错误重试、详情 A/B 竞态与失败隔离、基础模式账号范围等测试。

## 3. 改动文件

### 新增

- `frontend/src/theme.ts`
- `frontend/src/components/AppRail.vue`
- `frontend/src/components/MailboxTree.vue`
- `frontend/src/components/SpacePlaceholder.vue`
- `frontend/src/__tests__/MailboxTree.spec.ts`
- `frontend/src/__tests__/MailApp.spec.ts`
- `frontend/src/__tests__/theme.spec.ts`
- `docs/report/I1-ui-shell.md`

### 主要修改

- `frontend/src/styles.css`：语义 token、Element Plus 主色/圆角覆盖、滚动条与焦点。
- `frontend/src/main.ts`：启动前应用主题。
- `frontend/src/router.ts`：`/mail/core/:accountId?/:folder?/:itemId?` 与三个占位空间路由。
- `frontend/src/pages/MailApp.vue`：rail + 三栏、路由规范化、账号加载、itemId 账号解析、回退态同步隔离、路由级列表重试、搜索/草稿入口、Gmail 回跳。
- `frontend/src/stores/mailStore.ts`：账号范围加载、详情账号参数、`resolveMailAccount`、详情请求不再写共享状态、删除高级筛选与分类管理死代码。
- `frontend/src/components/MailList.vue`：移除本地选中和合并收件箱下拉，事件携带账号，重试交由页面按路由重放，搜索与状态分层。
- `frontend/src/components/MailDetailDrawer.vue`：嵌入式模式、请求序号、局部加载/错误/重试、账号参数、Lucide 图标。
- 其余组件：`AccessControlDialog`、`ComposeDialog`、`DailyBriefingCard`、`GlobalAgentDrawer`、`HelpDialog`、`ImapSmtpConnectForm`、`MailAccountsDialog`、`NativeMailboxDialog`、`PreSendCheckModal`、`SettingsDialog`、`LoginPage`、`RegisterPage` 统一 token 与图标。
- 测试与浏览器回归：`MailApp.spec.ts`、`WorkspaceAccountRegression.spec.ts`、`mailStore.spec.ts`、`MailboxTree.spec.ts`、`theme.spec.ts`、`e2e/mock-api.mjs`、`e2e/browser-smoke.mjs`、`e2e/README.md`、`vite.config.ts`、`package.json`、`package-lock.json`、`.gitignore`。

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
dist/assets/index-CENgbctb.css        430.44 kB
dist/assets/vue-vendor-B5cvLSfl.js    153.85 kB
dist/assets/index-6Sfh2XCS.js         180.52 kB
dist/assets/element-plus-VjgZcLuK.js  921.05 kB
✓ built in 18.58s
```

仅有 chunk 体积提示和 `@vueuse/core` PURE 注释警告，不影响构建。Windows 下需将 `TEMP/TMP` 指向工作区，规避系统临时目录删除权限问题。

### 单元测试

```powershell
npm run test
```

```text
Test Files  11 passed (11)
Tests       72 passed (72)
```

覆盖主题持久化、邮箱树折叠/展开、跨账号选择事件、账号范围加载、归档/草稿 workspace、基础模式 listMailbox / searchMailbox、简报与助手路由账号解析、回退态轮询隔离、列表路由重试、详情局部错误与 A/B 竞态、原列表分页与回复账号来源。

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
  - 无账号回退态：`/mail/core?unresolvedItem=:itemId`；该 query 存在时轮询与同步不刷新列表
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
  - emits：`selectMail(itemId, accountId?)`、`retry`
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
- `resolveMailAccount(itemId)`：只查询并校验账号，不写共享列表/详情状态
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
