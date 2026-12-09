# I1 工作台壳层与主题令牌

## 角色

实现 Agent。只在本工作树内改前端，不改后端。

## 目标

把现有单页工作台改造成「图标 rail + 三栏（范围 / 列表 / 详情）」的结构，并建立亮暗两套主题令牌。这是后续所有界面任务的地基。

## 上下文

- 结构规范：`docs/design/workspace-ia.md`
- 视觉规范：`docs/design/visual-language.md`
- 现状盘点：`docs/report/workspace-redesign-wave0.md`
- 技术栈：Vue 3 + TypeScript + Vite + Pinia + Element Plus，入口 `frontend/src/main.ts`。

## 范围

1. **主题令牌层**：重写 `frontend/src/styles.css`，用语义变量定义亮暗两套颜色（`--bg-app`、`--bg-panel`、`--bg-surface`、`--bg-hover`、`--border`、`--text-primary`、`--text-secondary`、`--text-tertiary`、`--accent`、`--danger`、`--warning`、`--success`），通过根元素上的主题标记切换；覆盖 Element Plus 的主色与圆角变量；清除组件里写死的 `#4f46e5` 一类色值。
2. **壳层**：新建 rail 组件与三栏布局，rail 含 Core / Agent Mail / Bots 三个入口，底部通知、设置、账户头像（头像先做静态占位，点击弹出简单账户卡片）。
3. **路由**：把 `/mail` 扩展为 `/mail/core/:accountId?/:folder?/:itemId?`，其余空间先用占位页；URL 承载空间、范围与选中项；保留 Gmail 授权回跳的处理。
4. **Core 三栏接线**：左栏先用现有的文件夹与账号数据渲染邮箱树（账号节点 + 标准文件夹），中栏复用 `MailList`，右栏复用 `MailDetailDrawer` 并去掉遮罩与关闭按钮。
5. **清理**：移除合并收件箱下拉；移除顶栏的「AI 工作台 / 基础模式」徽章；移除用 emoji 充当功能图标的写法。

## 不在范围

- 后端任何改动，包括文件夹树接口（另立任务）。
- 通知空间、Agent Mail、Bots 的完整实现（本任务只留占位路由）。
- 设置窗口的标签页内容（另立任务），本任务只提供入口与占位页。
- Electron 打包。

## 约束

- 颜色一律走语义变量，组件内不写死色值。
- 图标用 Lucide（`lucide-vue-next`），不使用 emoji。
- 不出现紫色、渐变、胶囊形主按钮。
- 现有 `MailList`、`MailDetailDrawer`、`ComposeDialog`、`PreSendCheckModal` 作为内容层复用，不重写其业务逻辑。
- 选中项收敛为路由单一来源，去掉 `MailList` 内的本地选中状态。
- 保持 `sanitizeHtml`、`api/client.ts` 不动。

## 验收

1. `npm run build` 通过，`npm run test` 通过（允许更新钉住旧结构的 spec，但要说明改了什么、为什么）。
2. 开发服务器启动后，rail 可切换空间；Core 三栏能完成「选文件夹 → 打开邮件 → 阅读」整条路径。
3. 亮暗主题可切换，刷新后保持；无组件残留写死色值（用 grep 自查并在报告里给命令与结果）。
4. 刷新页面后，文件夹与选中邮件仍能恢复。
5. 提交信息说明改了什么、影响哪些旧行为，按阶段拆分。

## 回报

完成后给出：改动文件清单、验收命令与输出、已知遗留问题、与后续任务的接口（路由路径、组件 props）。
