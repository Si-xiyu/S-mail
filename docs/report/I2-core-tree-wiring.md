# I2 Core 邮箱树接线实施报告

对象：`dev/ui-core-tree` 分支上的 Core 左栏接线。依赖的 I1 壳层与 C1 `GET /api/v1/mailbox/tree` 均已在集成分支。未改动 `frontend/src/router.ts`、`frontend/src/components/SettingsDialog.vue` 与后端。

## 1. 结论

- Core 左栏改为消费 `GET /api/v1/mailbox/tree`：按账号分组，账号显示邮箱地址、服务商标记、未读总数和连接状态；文件夹名称、顺序与未读数全部来自接口。
- 非标准文件夹归入每个账号的「其他文件夹」分组，选择时使用接口返回的原始 `key`（区分大小写），不再被前端改写成标准文件夹。
- 选择账号或文件夹都会写入 `/mail/core/:accountId?/:folder?/:itemId?` 并加载中栏列表；中栏选中项与右栏详情继续以路由为唯一来源，刷新后可恢复。
- 空树显示连接邮箱引导；列表为空显示简洁提示；加载与失败状态只在左栏内表达，不使用整页 toast。
- 未读数直接显示接口值，前端不按列表或选择状态自行累加。

## 2. 路由说明

**未修改 `router.ts`。** 现有路由 `/mail/core/:accountId?/:folder?/:itemId?` 已能承载任意字符串 `folder`，本次只改了 `MailApp.vue` 的解析逻辑：

- 标准文件夹（`INBOX`、`DRAFTS`、`SENT`、`TRASH`、`JUNK`、`ARCHIVE`）统一规范为大写；
- 其他文件夹按接口 `key` 精确匹配，保留大小写与中文；
- 路由中的文件夹在树中不存在时回落到 `INBOX`，避免刷新后停留在失效范围；
- 选择账号时进入该账号的 `INBOX`；账号节点的展开/收起由独立按钮处理，不改变选中范围。

## 3. 改动文件

### 新增

- `docs/report/I2-core-tree-wiring.md`

### 修改

- `frontend/src/types/mail.ts`：新增 `MailboxTreeAccount`、`MailboxTreeFolder`、`MailboxTreeResponse`、`MailboxTreeProvider`。
- `frontend/src/api/client.ts`：新增 `getMailboxTree()`，复用现有 axios 实例与响应拦截器。
- `frontend/src/stores/mailStore.ts`：
  - 新增 `mailboxTree`、`mailboxTreeLoading`、`mailboxTreeError`、`mailboxTreeLoaded`、`loadMailboxTree()`、`refreshMailboxTree()`；
  - 标准文件夹走 workspace 视图，其他文件夹改走 `GET /mailbox/search?folder=原始key`；
  - 打开邮件、刷新列表后静默同步树计数；退出登录清空树状态。
- `frontend/src/components/MailboxTree.vue`：
  - 使用账号树渲染，显示账号未读、服务商标记、状态点；
  - 文件夹标签与未读数来自接口，标准文件夹按接口顺序渲染；
  - 新增「其他文件夹」分组与折叠；
  - 新增 `selectAccount` 事件，`selectFolder` 支持原始 key。
- `frontend/src/pages/MailApp.vue`：接入树加载、路由文件夹规范化、账号选择、空树引导与树重试。
- `frontend/src/components/MailList.vue`：空列表文案区分搜索无结果与文件夹为空。
- `frontend/src/__tests__/MailboxTree.spec.ts`、`MailApp.spec.ts`、`mailStore.spec.ts`：覆盖树渲染、未读、其他文件夹、账号/文件夹路由联动、原始 key 请求与空树引导。
- `frontend/e2e/mock-api.mjs`、`frontend/e2e/browser-smoke.mjs`：替身新增邮箱树接口，并增加账号未读数、其他文件夹与 URL 的浏览器回归。

## 4. 与 C1 接口的字段对应关系

接口：`GET /api/v1/mailbox/tree`，响应 `data` 为 `{ accounts: [...] }`。

| C1 字段 | 前端使用位置 | 说明 |
| --- | --- | --- |
| `accounts[].accountId` | 路由 `accountId`、树的选中态、列表 `accountId` | 与 `GET /mailbox`、详情接口的账号 ID 一致 |
| `accounts[].email` | 账号行地址 | 直接展示，不做二次拼接 |
| `accounts[].provider` | 账号行服务商标记 | `GMAIL→G`、`NATIVE→N`、`IMAP→I` |
| `accounts[].displayName` | 账号行 `title` | 中文服务商名由后端给出 |
| `accounts[].connected` | 状态点、空树判断 | 未连接显示红色状态点 |
| `accounts[].status` | 状态点 title | `ACTIVE` 为正常；其他状态显示橙色状态点 |
| `accounts[].unreadCount` | 账号行未读徽标 | 直接展示，不自行汇总 |
| `accounts[].folders[].key` | 路由 `folder`、列表请求 | 标准为六大 key；其他为原始文件夹标识 |
| `accounts[].folders[].label` | 文件夹名称 | 前端不再维护中文映射表 |
| `accounts[].folders[].kind` | 标准/其他分组 | `standard` 进入主列表，`other` 进入「其他文件夹」 |
| `accounts[].folders[].count` | 暂未展示 | 作为后续文件夹总数展示的现成字段 |
| `accounts[].folders[].unreadCount` | 文件夹未读徽标 | 直接展示 |

说明：后端账号级 `unreadCount` 只汇总收件箱与垃圾邮件，文件夹级 `unreadCount` 为完整值；前端按接口原样显示，不做折算。

## 5. 验收命令与输出

### 类型检查与构建

```powershell
cd frontend
$env:TEMP = '<repo>/frontend/.tmp'; $env:TMP = $env:TEMP
npm run build
```

通过。关键输出：

```text
✓ 3270 modules transformed.
dist/index.html                         0.56 kB
dist/assets/index-CvQuq96K.css        431.53 kB
dist/assets/index-DCS9f7rY.js         184.29 kB
dist/assets/element-plus-VjgZcLuK.js  921.05 kB
✓ built in 29.82s
```

仅有既有 `@vueuse/core` PURE 注释与 Element Plus chunk 体积提示。

### 单元测试

```powershell
npm run test
```

```text
Test Files  11 passed (11)
Tests       79 passed (79)
```

新增覆盖：树按账号分组与接口标签、账号/文件夹未读、其他文件夹展开与原始 key 选择、账号与文件夹路由联动、非标准文件夹走 `mailbox/search`、空树引导。

### 浏览器回归

```powershell
$env:E2E_CHROMIUM_EXECUTABLE='C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$env:E2E_APP_PORT='5183'
$env:E2E_MOCK_PORT='8082'
npm run test:e2e
```

```text
PASS loads workbench rail and mailbox scope
PASS renders account tree unread badges and non-standard folders
PASS switches between rail spaces
PASS selects a folder, opens a mail and reads it
PASS restores folder and selected mail after reload
...
PASS all browser smoke assertions
E2E PASS
```

### 约束自查

```powershell
Get-ChildItem -Recurse -File frontend/src -Include *.vue |
  Select-String -Pattern '#[0-9a-fA-F]{3,8}\b|rgba?\('
```

结果：`NO_HARDCODED_COLORS_IN_NEW_VUE`。本次新增样式只使用 I1 语义变量（`--accent`、`--accent-soft`、`--warning`、`--danger` 等）。

## 6. 已知遗留

1. **账号 `unreadCount` 口径**：后端只汇总 INBOX + JUNK，其他文件夹未读只体现在文件夹徽标。若产品要求账号徽标汇总全部文件夹，需要 C1 调整，前端已按接口展示。
2. **文件夹总数**：接口已返回 `count`，本次按任务只展示未读数，未增加总数展示。
3. **其他文件夹折叠状态**：账号展开状态会持久化；「其他文件夹」折叠状态仅当前会话内保留。
4. **搜索范围**：沿用现有中栏搜索；在非标准文件夹内搜索时会带 `folder` 原始 key，但未重新设计高级筛选。
5. **实时性**：树在打开邮件、列表刷新和轮询刷新后静默同步；不是独立长连接推送。
6. **Element Plus 体积**：单 chunk 仍超过 500 kB，属既有依赖体积提示。
