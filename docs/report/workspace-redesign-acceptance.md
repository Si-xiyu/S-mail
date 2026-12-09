# 工作台改版验收记录

基线 `dev/workspace-redesign`（`c43b826`）已合并壳层、邮箱树、设置窗口、Agent Mail、通知空间、Bot 会话后端与 QQ 主机策略。后续在 `dev/workspace-redesign-2` 验收两条待合分支及原生邮箱流程。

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

### 后续集成验收

- 先合入 `origin/fix/qq-host-policy-and-start-all`（`d9ae0ca`）。Windows PowerShell 解析 `start-all.ps1` 无报错，文件字节均为 ASCII。OAuth 回调日志随后改为只保留异常类型（`a0eac92`）。
- 再合入 `dev/ui-bots`（`75c359a`）。`97d5082` 修复测试夹具文案并验证空的自动运行列表；工作台接入 Bots 三栏及会话路由后，`npm run test` 通过 16 个文件、98 项测试，`npm run build` 成功。生产构建仍有依赖注解和分块大小警告。
- `mvn -B -f backend/pom.xml test package` 通过 217 项 Core 测试并完成打包；`mvn -B -f server/pom.xml test` 通过 29 项原生邮箱 Server 测试。
- Edge 使用本次启动的 Core（H2 dev，8180）、Vite（5187）、Python Agent（8000，规则模式）和原生邮箱 Server（8090，内存 H2）。Bots 创建会话后返回真实回复，会话标题更新，刷新后恢复原会话与消息，前进后退能在两个会话间切换，自动运行无创建入口及输入框。设置独立窗口内，创建原生邮箱、拒绝错误确认地址、永久删除、同地址重建均通过，无页面脚本异常。
- 本次验收未执行实际 Gmail OAuth 和外部邮箱收发。浏览器回归仅使用本地服务，原生 Server 的公网 SMTP 监听未开启。

## 2. 未完成

| 项 | 状态 | 位置 |
| --- | --- | --- |
| Agent Mail 端到端 | 空状态可用；缺少真实原生邮箱的收发演示；All 视图只合并各地址收件箱首页 | `dev/ui-agent-mail` 已合入 |
| 通知分类 | 只有发信审批有真实数据；连接失败、安全访问、Key 过期、自动运行失败为空占位 | `dev/ui-notifications` 已合入 |
| 存储架构 | 仅有设计文档；代码仍为 H2/MySQL，客户端 SQLite 未实现 | `docs/design/storage-architecture.md` |
| 设置标签页 | 六个标签页可渲染；Agent 与 Mail Key 的实际编辑能力未逐项回归 | `frontend/src/pages/SettingsPage.vue` |
| Electron 包装 | 未开始 | — |
| 多设备同步 | 预留，仅头像与账户占位 | — |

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
