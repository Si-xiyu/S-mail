# SMail 前端开发指南

前端是 Vue 3 单页应用，以 `/auth/login`、`/auth/register` 和 `/mail` 为入口。开发环境由 Vite 把 `/api` 转发给 Spring Boot，生产环境由同域 HTTPS 入口代理业务请求。启动和构建命令见 [运行与部署指南](../RUNNING_GUIDE.md)。

| 代码 | 当前职责 |
| --- | --- |
| [MailApp.vue](../frontend/src/pages/MailApp.vue) | 工作台布局、邮件详情抽屉，以及通知轮询和刷新 |
| [Sidebar.vue](../frontend/src/components/Sidebar.vue)、[TopBar.vue](../frontend/src/components/TopBar.vue) | 文件夹、智能视图、标签、搜索和设置入口 |
| [MailList.vue](../frontend/src/components/MailList.vue)、[MailDetailDrawer.vue](../frontend/src/components/MailDetailDrawer.vue) | 邮件列表、批量操作、详情、附件、回复与转发 |
| [ComposeDialog.vue](../frontend/src/components/ComposeDialog.vue) | 撰写、浏览器草稿、附件上传和 AI 辅助写信 |
| [SettingsDialog.vue](../frontend/src/components/SettingsDialog.vue) | 个人信息、AI 配置和通知轮询设置 |
| [mailStore.ts](../frontend/src/stores/mailStore.ts) | 用户会话、邮件列表、详情缓存、分页和操作 |
| [client.ts](../frontend/src/api/client.ts)、[mail.ts](../frontend/src/types/mail.ts) | HTTP 请求封装和前端类型 |

列表和详情用 `itemId` 表示当前用户邮箱中的条目。线程和部分 AI 接口用 `mailId` 表示邮件原文。关闭 AI 时使用基础邮箱接口，启用 AI 时可使用 Workspace 聚合视图。邮件 HTML 在详情和相关视图渲染前经现有的 [净化器](../frontend/src/utils/sanitizeHtml.ts) 处理。

侧栏「邮箱账号」通过 [MailAccountsDialog.vue](../frontend/src/components/MailAccountsDialog.vue) 提供 Gmail 授权、QQ 和已开通的项目邮箱连接及同步操作。收件箱和详情显示邮件来源，账号筛选与搜索和分页共用后端作用域。写信可选发件账号，回复默认使用原邮件账号。接口与联调范围见 [前端 API](./api/frontend-api.md)及 [实施与验收记录](./design/unified-inbox.md)。原生邮箱自助管理、完整地址删除确认、Key 权限和审批界面按 [CONTEXT.md](../CONTEXT.md) 的规则实现。
