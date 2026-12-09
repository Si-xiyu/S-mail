# 工作台改版 Wave 0 盘点记录

对象：从现有单页工作台迁移到[信息架构](workspace-ia.md)所定的 rail + 三栏结构。本文只记录事实与缺口，不是决策。日期 2026-12-09，基线 `d7b88b6`。

## 前端（R1）

- 列表、分页、搜索、加载状态集中在 `mailStore`（frontend/src/stores/mailStore.ts:68）。`MailList` 只渲染。
- 选中项有三份：`MailApp.selectedItemId`（驱动详情，frontend/src/pages/MailApp.vue:24）、`MailList` 本地 ref（行高亮）、store 的 `selectedItemIds`（批量选择）。三者互不同步。
- `MailDetailDrawer` 是手写 overlay + aside（frontend/src/components/MailDetailDrawer.vue:691），去掉遮罩即可作为右栏。
- 文件夹与账号是两个正交变量：`currentLabel` 一个字符串同时承载标准文件夹、智能视图、数字分类；账号另用 `inboxAccountId`，且只在 `INBOX` 时生效（frontend/src/stores/mailStore.ts:45、:321）。
- 通知被拆成两处：未读计数轮询（`pollNotifications`）与发信审批（`mailboxAdminStore.approvals`，界面在 `AccessControlDialog`）。没有通知流接口。
- `aiEnabled` 决定列表取数走 workspace 聚合接口还是基础接口（frontend/src/stores/mailStore.ts:339），IA 中没有对应概念，需要在壳层重构时决定去留。
- 全局样式无令牌层（frontend/src/styles.css:13），14 个组件各自写死色值。
- 路由 URL 不承载任何文件夹或邮件（frontend/src/router.ts:23），刷新即丢状态。
- 单测钉住旧结构：`SidebarFolders.spec`、`WorkspaceAccountRegression.spec`、`SettingsDialog`/`AccessControlDialog` 的 spec。

## 文件夹能力（R2）

- 文件夹是 `mailbox_item.folder` 的字符串列，取值 `INBOX`、`SENT`、`DRAFTS`、`TRASH`、`JUNK`、`ARCHIVE`。
- 已存在 Provider 侧映射：Gmail 按标签（backend/src/main/java/com/smartmail/provider/GmailProvider.java:170）；IMAP 按系统标志与名称（含中文「已发送」「已删除」「垃圾邮件」等，ImapSmtpProvider.java:340–354）；原生邮箱固定 `INBOX`（NativeMailProvider.java:95）。
- `WorkspaceViewResponse` 是扁平的 `{key,label,count}` 列表，没有 `accountId`、父子关系或服务商来源（frontend/src/types/mail.ts:554）。这是 Core 邮箱树无法实现的直接原因。
- 未读数按文件夹聚合，没有账号维度（frontend/src/types/mail.ts:488）。
- 现有列表头有「所有邮箱」合并视图（frontend/src/components/MailList.vue:117），与 IA「不提供合并收件箱」冲突。

## Bots（R3）

- Python 侧没有持久化：`agent/app` 下没有建表或写库，`session_id` 只用于拼 action id（agent/app/services/tool_router.py:281）。对话历史目前不落库。
- 需要新增会话与消息存储，以及 Core 侧会话列表接口。自动化流程（收信触发、定时）没有任何基础，按决定延后一轮。

## 通知与审批（R4）

- 通知只有 `GET /api/v1/notifications/poll`，返回未读与各类计数，没有通知条目、分类或详情（backend/src/main/java/com/smartmail/notification/controller/NotificationController.java）。
- 审批在 `agentkey` 包内：`AgentApprovalService`、`ApprovalStatus`、`AgentApprovalController`、`AgentApprovalInternalController`，前端入口在顶栏与侧栏两处，都指向 `AccessControlDialog`。
- 新分类中只有「待审批发信」有数据来源；Key 过期、连接或 API 失败、自动运行失败、安全与访问都没有事件源。

## 汇总：三个前置缺口

1. **账号 × 文件夹树接口**（阻塞 Core）。
2. **通知条目流接口**（阻塞通知空间）。
3. **Bot 会话存储与接口**（阻塞 Bots，工作量最大）。

## 未验证

- `ApprovalStatus` 的具体取值未核对。
- 后端是否已在 Java 侧留存对话记录，未逐文件确认。
- 原生邮箱的文件夹是否只有 `INBOX`，未核对 Server 侧存储。
