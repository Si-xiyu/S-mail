# I5 设置独立窗口

## 角色

前端实现 Agent（轻量任务）。只改前端，不改后端。

## 依赖

在 I1 合入后开始：需要 I1 提供的 `/settings` 路由占位、主题令牌与 rail 入口。本任务替换该占位页，不改 `router.ts` 的所有权文件（如需改路由，只允许改占位条目本身）。

## 目标

把现有的 `SettingsDialog` 弹窗改成独立窗口页面，按信息架构提供六个标签页：通用、外观、邮箱账户、Agent、Mail Key、通知。

## 上下文

- 结构规范：`docs/design/workspace-ia.md` §8
- 视觉规范：`docs/design/visual-language.md`
- 现有实现：`frontend/src/components/SettingsDialog.vue`（自定标签：AI 插件配置 / 账户与安全 / 邮件同步）、`MailAccountsDialog.vue`、`NativeMailboxDialog.vue`、`AccessControlDialog.vue` 中的 Key 与审批部分。

## 范围

1. 新建独立页面（建议 `frontend/src/pages/SettingsPage.vue`，子面板放 `frontend/src/views/settings/`），左侧标签导航 + 右侧内容。
2. 从 rail 底部设置入口以独立窗口打开：浏览器用 `window.open('/settings', …)`；保留同路由直接访问的能力。
3. 六个标签页的内容：
   - **通用**：语言、时区或时间格式、默认邮箱。
   - **外观**：亮色 / 暗色 / 跟随系统，列表密度。
   - **邮箱账户**：Gmail 授权、QQ 与通用 IMAP/SMTP 连接、原生邮箱创建与删除、同步状态与手动同步。复用 `ImapSmtpConnectForm`。
   - **Agent**：Bot 列表、每只 Bot 绑定的 Key、自动化流程（本阶段只做只读占位，标注「即将支持」）。
   - **Mail Key**：列表（掩码、所属邮箱、绑定 Bot 或「外部」、权限摘要、最近使用、撤销）、签发入口。
   - **通知**：分类开关，对应通知空间的分类。
4. 移除 `SettingsDialog`，把仍被引用的逻辑迁入新页面。

## 不在范围

- 后端接口新增；缺的接口用现有接口组合或只读占位，并在回报中列出缺口。
- 通知条目流、Bot 会话存储（另立任务）。
- 主题令牌与壳层（I1 的职责）。

## 约束

- 颜色只用 I1 定义的语义变量，组件内不写死色值。
- 图标用 Lucide，不使用 emoji。
- 不引入新的 UI 组件库；Element Plus 只用于表单控件。
- 所有破坏性操作（永久删除原生邮箱、撤销 Key）需二次确认，永久删除按 `CONTEXT.md` 要求输入完整地址。

## 验收

1. `npm run build` 与 `npm run test` 通过；更新因移除 `SettingsDialog` 而失效的测试，并说明原因。
2. 从 rail 打开设置得到独立窗口；直接访问 `/settings` 也能打开。
3. 六个标签页可切换，邮箱账户与 Mail Key 使用真实接口；缺失能力的占位明确标注。
4. 亮暗主题下显示正常。

## 回报

改动文件、验收命令与输出、接口缺口清单、与 I1 路由的衔接方式。
