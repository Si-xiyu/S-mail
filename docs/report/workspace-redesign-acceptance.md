# 工作台改版验收记录

分支 `dev/workspace-redesign`，合并了壳层、邮箱树、设置窗口、Agent Mail、通知空间、Bot 会话后端与 QQ 主机策略。本文记录已验证的事实、未完成项和运行方式。

## 1. 已验证

### 构建与测试

- 前端 `npm run build` 通过；`npm run test` 14 个文件、92 项通过。
- 后端 `mvn -DskipTests compile` 通过；邮箱树 10 项、种子与升级 2 项、Bot 会话 6 项、事务 5 项、副作用顺序 1 项、Provider 主机策略 6 项均通过。

### 真实后端联调

用 dev 配置启动 Spring Boot（H2），演示账号 `demo@smartmail.local`：

- `/api/v1/mailbox/tree` 返回账号、六个标准文件夹、非标准文件夹与未读数，账号未读口径与通知服务一致。
- `/api/v1/mailbox` 列表返回条目，分页与文件夹筛选正常。
- 浏览器（Edge）走完 Core 路径：邮箱树 → 收件箱 → 列表 → 详情，无脚本错误。
- 设置独立窗口 `/settings` 六个标签页渲染，亮暗主题切换并持久化。
- 通知空间渲染分类与待审批列表。
- Agent Mail 在演示数据下显示空状态（演示账号是 QQ IMAP，没有原生 Agent 地址），无脚本错误。

截图与脚本：`C:\Users\16832\AppData\Local\Temp\smail-accept\`（core、detail、settings、settings-dark、agent-mail、notifications）。

## 2. 未完成

| 项 | 状态 | 位置 |
| --- | --- | --- |
| Bots 页面 | 构建通过，`BotsPage.spec` 1 项失败；未合入，空间仍是占位 | 分支 `dev/ui-bots` 提交 `c13e91a` |
| Agent Mail 端到端 | 空状态可用；缺少真实原生邮箱的收发演示；All 视图只合并各地址收件箱首页 | `dev/ui-agent-mail` 已合入 |
| 通知分类 | 只有发信审批有真实数据；连接失败、安全访问、Key 过期、自动运行失败为空占位 | `dev/ui-notifications` 已合入 |
| 存储架构 | 仅有设计文档；代码仍为 H2/MySQL，客户端 SQLite 未实现 | `docs/design/storage-architecture.md` |
| 设置标签页 | 六个标签页可渲染；Agent 与 Mail Key 的实际编辑能力未逐项回归 | `frontend/src/pages/SettingsPage.vue` |
| Electron 包装 | 未开始 | — |
| 多设备同步 | 预留，仅头像与账户占位 | — |
| 原生邮箱删除/重建 | 接口与测试存在；新壳层下的浏览器回归未做 | `NativeMailboxDialog` |

## 3. 环境注意

- Windows 下 `npm run build` 需要把 `TMP`/`TEMP` 指到项目内目录，否则 esbuild 清理临时文件会被拒绝。
- 本机没有 Playwright 的 Chrome，浏览器回归用 Edge（`E2E_CHROMIUM_EXECUTABLE`）并避开被其它会话占用的 5173。
- 前端 dev server 用 `npm run dev -- --port 5184`；后端 dev 用 `mvn spring-boot:run -Dspring-boot.run.profiles=dev`，默认 8080。
- 演示账号：`demo@smartmail.local` / `Password123!`。

## 4. 运行方式

```bash
# 后端
cd integration/backend && mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 前端
cd integration/frontend && npm run dev -- --port 5184
```

打开 `http://127.0.0.1:5184/mail/core`，用演示账号登录。
