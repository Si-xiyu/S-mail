# 工作台改版验收记录

基线 `dev/workspace-redesign`（`c43b826`）已合并壳层、邮箱树、设置窗口、Agent Mail、通知空间、Bot 会话后端与 QQ 主机策略。后续在 `dev/workspace-redesign-2` 验收两条待合分支及原生邮箱流程。当前集成点为 `522b7ee`，SQLite 客户端存储与通知抽屉已合入；`main` 仍在 `0ed312e`。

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
- 通知空间渲染分类与待审批列表（当时为三栏空间；2026-12-10 已改为右侧抽屉，见第 8 节）。
- Agent Mail 在演示数据下显示空状态（演示账号是 QQ IMAP，没有原生 Agent 地址），无脚本错误。

截图与脚本：`C:\Users\16832\AppData\Local\Temp\smail-accept\`（core、detail、settings、settings-dark、agent-mail、notifications）。

### 后续集成验收

- 先合入 `origin/fix/qq-host-policy-and-start-all`（`d9ae0ca`）。Windows PowerShell 解析 `start-all.ps1` 无报错，文件字节均为 ASCII。OAuth 回调日志随后改为只保留异常类型（`a0eac92`）。
- 再合入 `dev/ui-bots`（`75c359a`）。`97d5082` 修复测试夹具文案并验证空的自动运行列表；工作台接入 Bots 三栏及会话路由后，`npm run test` 通过 16 个文件、98 项测试，`npm run build` 成功。生产构建仍有依赖注解和分块大小警告。
- `mvn -B -f backend/pom.xml test package` 通过 217 项 Core 测试并完成打包；`mvn -B -f server/pom.xml test` 通过 29 项原生邮箱 Server 测试。
- Edge 使用本次启动的 Core（H2 dev，8180）、Vite（5187）、Python Agent（8000，规则模式）和原生邮箱 Server（8090，内存 H2）。Bots 创建会话后返回真实回复，会话标题更新，刷新后恢复原会话与消息，前进后退能在两个会话间切换，自动运行无创建入口及输入框。设置独立窗口内，创建原生邮箱、拒绝错误确认地址、永久删除、同地址重建均通过，无页面脚本异常。
- 本次验收未执行实际 Gmail OAuth 和外部邮箱收发。浏览器回归仅使用本地服务，原生 Server 的公网 SMTP 监听未开启。

## 2. 基线记录中的遗留项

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

## 5. 终验复跑环境

使用单独的 H2 测试环境。以下各进程分别在自己的模块目录启动，测试库与存储目录不要指向实际数据。

| 进程 | 启动与配置 |
| --- | --- |
| Core | `mvn -B -f backend/pom.xml test package`。在 `backend` 中运行 `java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev --server.address=127.0.0.1 --server.port=8180`。设置 `SMARTMAIL_AGENT_BASE_URL=http://127.0.0.1:8181`、`SMARTMAIL_NATIVE_SERVER_BASE_URL=http://127.0.0.1:8190` 和与原生 Server 一致的 Token、域名。设 `SMARTMAIL_LLM_ENABLED=false` 和 `SMARTMAIL_AGENT_KEY_STUB_ENABLED=false`，使用内置规则回复和真实数据库 Key 校验。 |
| Agent | 在 `agent` 中运行 `python -m uvicorn app.main:app --host 127.0.0.1 --port 8181`，设置 `SMARTMAIL_BACKEND_BASE_URL=http://127.0.0.1:8180`。 |
| Server | `mvn -B -f server/pom.xml test package`。在 `server` 中运行 `java -jar target/smartmail-server-0.1.0-SNAPSHOT.jar`。设置 `SMARTMAIL_SERVER_PORT=8190`、`SMARTMAIL_SERVER_DB_URL=jdbc:h2:mem:smail-final;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1`，使用独立存储目录。设 `SMARTMAIL_NATIVE_SMTP_BIND=127.0.0.1`、`SMARTMAIL_NATIVE_SMTP_PORT=8255`、`SMARTMAIL_NATIVE_DELIVERY_MODE=relay`、`SMARTMAIL_NATIVE_RELAY_HOST=127.0.0.1`、`SMARTMAIL_NATIVE_RELAY_PORT=8255`，本机验收将 `SMARTMAIL_NATIVE_RELAY_STARTTLS` 和 `SMARTMAIL_NATIVE_RELAY_STARTTLS_REQUIRED` 设为 `false`。 |
| Vite 与 Edge | 从 `frontend` 执行 `npm ci`。把 `TMP`、`TEMP` 指到 `frontend/.tmp`，设置 `VITE_API_TARGET=http://127.0.0.1:8180`，运行 `npm run dev -- --port 5187 --strictPort`。等 Core 完成演示数据初始化后运行 `node e2e/workspace-acceptance.mjs`。截图见 `frontend/e2e/.artifacts/workspace-acceptance/`。 |

环回 SMTP 只收发脚本创建的 `@smail.local` 地址。使用演示环境的默认原生 Server Token 时，Core 和 Server 都使用 `smartmail-server-dev-token`。该 Token 仅适用于隔离的本机演示环境。

## 6. 需要 Owner 参与的外部邮箱验证

1. 准备专用测试 Gmail、可开 IMAP/SMTP 的测试 QQ 邮箱、一个接收验证邮件的测试地址，以及要验证通用 IMAP/SMTP 时可用的独立测试邮箱与主机配置。全程使用测试邮件和附件。
2. Gmail 在 Google Cloud 启用 Gmail API，设置同意屏幕与测试用户，创建 Web OAuth 客户端。登记实际前端 origin 下的回调。当前复跑端口可用 `http://localhost:5187/api/v1/mail-accounts/gmail/callback`，浏览器也从 `http://localhost:5187` 打开。
3. 通过本机受限配置向 Core 注入 `SMARTMAIL_GMAIL_CLIENT_ID`、`SMARTMAIL_GMAIL_CLIENT_SECRET` 和 `SMARTMAIL_GMAIL_CALLBACK`。Owner 在工作台登录后打开「设置 → 邮箱账户 → 连接 Gmail」，先走一次取消授权，验证失败提示与重新连接入口。再由 Owner 在 Google 页面授权，验证回到工作台、账号显示已连接且地址栏清除了 `gmail` 状态参数。
4. QQ 由 Owner 在邮箱账户设置开启 IMAP/SMTP，生成并在工作台录入专用授权码；通用邮箱在工作台填入受控测试主机、端口和加密方式，先测试连接，再连接并同步。授权码和密码只进入受限配置或应用的输入框。
5. 从已连接的测试邮箱分别同步一封含附件的测试邮件，搜索主题、打开详情、下载附件并核对大小或哈希。从该身份回复或发新邮件给事先批准的测试收件地址，在实际收件端核对到达和内容。记录测试日期、提交号、脱敏账号、状态和结果，截图避开 OAuth 回调查询参数、完整授权码、登录令牌和未脱敏邮件内容。

当前没有执行真实 Gmail 授权或外部邮箱互投。只有 Owner 完成授权并提供约定的测试收件范围后才能记录这些结果。

## 7. 逐项终验记录

编号与[验收清单](../tasks/acceptance-checklist.md)一致。环回 SMTP 结果记为本地协议验收。用例中的 Core、Agent 和 Server 为实际应用进程。

| 项 | 当前证据 | 判定 |
| --- | --- | --- |
| 1 | Edge 登录后通过 rail 访问 Core、Agent Mail、Bots、设置，账户按钮可见；通知是 rail 底部铃铛打开的抽屉。 | 通过 |
| 2 | Edge 打开各空间列表与详情，截图见本报告的 artifacts 目录。 | 通过 |
| 3 | Core 邮件详情和 Bots 会话在刷新后恢复原路由与选中项。 | 通过 |
| 4 | Edge 前进后退恢复 Core 和 Agent Mail 空间，以及两个 Bots 会话。 | 通过 |
| 5 | Edge 显示按邮箱分组的未读树；`MailboxTreeApiTest` 核对断开状态、待删除原生邮箱过滤和账号隔离。 | 通过 |
| 6 | Edge 核对演示账号的六个标准文件夹；`MailboxTreeApiTest` 核对非标准文件夹和列表总数。 | 通过 |
| 7 | 环回 SMTP 投递后，Core 同步原生邮件；Edge 从收件箱打开详情，已读请求成功且刷新后仍为已读。 | 通过 |
| 8 | Edge 核对 Core 界面无合并收件箱。 | 通过 |
| 9 | `AgentInboxApiTest` 覆盖多地址、排序、分页、精确总数与用户隔离。Edge 经环回 SMTP 同步 21 封邮件，验证 All API 和浏览器两页无重叠。MySQL Core 的独立复验返回 1、1、0 条，三页总数均为 2。 | 通过 |
| 10 | Edge 签发声明绑定内置助手的只读 Key，实际读取原生邮件，头部显示「外部 Key · 绑定 SMail 助手」、掩码和读取动作。历史无绑定的邮件保持外部 Key 归因。 | 通过 |
| 11 | Edge 空库显示创建 Agent 邮箱的入口。 | 通过 |
| 12 | Edge 显示内置助手、聊天会话和只读筛选；`BotsPage.spec.ts` 与 `BotSessionList.spec.ts` 覆盖列表和筛选。 | 通过 |
| 13 | Edge 向实际 Python Agent 发消息并收到规则模式回复，刷新后原始消息与回复仍可读。 | 通过 |
| 14 | Edge 核对自动运行空列表、无创建入口和无输入框。 | 通过 |
| 15 | 在通知抽屉内展开条目完成批准/驳回，经环回 SMTP 真实送达；安全与访问条目展开即自动已读、可标为已处理，刷新后状态保留。MySQL Core 确认连接失败按账号和日期去重及用户隔离。 | 通过 |
| 16 | 旧 Key 审批对话框只显示状态和详情，「在通知抽屉中处理审批」按钮打开抽屉；对话框内没有批准、驳回或重试动作。 | 通过 |
| 17 | 抽屉内「Key 即将过期」显示明确的空占位，待审批角标按处理状态刷新。Key 尚无到期字段，自动运行失败暂无来源。 | 通过 |
| 18 | Edge 打开独立设置窗口并逐一核对通用、外观、邮箱账户、Agent、Mail Key、通知。 | 通过 |
| 19 | Edge 验证原生邮箱创建、删除与同地址重建，以及测试 Key 签发、撤销。Gmail、QQ 和通用 IMAP/SMTP 的真实连接需 Owner 操作。 | 外部授权待验 |
| 20 | Edge 实际输入错误地址被拦截，输入完整正确地址才删除。 | 通过 |
| 21 | Edge 验证亮色、暗色、跟随系统，以及暗色刷新后持久化。 | 通过 |
| 22 | 源码检查通过，Edge 核对实际渲染控件的计算样式、图标与按钮外观。 | 通过 |
| 23 | 已修正信息提示与状态的强调色，源码检查的渲染路径中无剩余项，Edge 验证 rail、Core 和 Bots。 | 通过 |
| 24 | Edge 通过本地原生邮箱验证同步、搜索、附件下载和发信送达。真实 Gmail/QQ 收发仍需外部账号和指定收件地址。 | 外部授权待验 |
| 25 | 合入 SQLite 与通知抽屉后，Core 267 项、前端 125 项、Server 29 项、Agent 45 项测试全部通过，前端生产构建通过。 | 通过 |
| 26 | Edge 连接实际 H2 Core、Python Agent 和原生 Server，完整脚本 2/2 退出码 0、20 个检查点全过（含通知抽屉、审批送达、深链与视觉审计），无页面 JS 错误。 | 通过 |
| 27 | 本记录保留命令、产物和遗留。各波次记录见文档索引。 | 通过 |
| 28 | 本地合并提交串联各波次，日志、缓存、截图和构建产物在忽略目录。 | 通过 |

### MySQL 迁移复验

Lead 使用单独数据目录启动本机 MySQL 8.0.41（`127.0.0.1:8336`）。在旧 `01_schema.sql` 创建的测试库写入一条哨兵用户，连续执行两次通知迁移，再用更新后的 `01_schema.sql` 在另一个测试库新装。两库各有 22 张表，`notification_state` 均有四列主键，旧库保留一条哨兵用户。结果保存在本地 `backend/target/final-mysql/migration-summary.log`。

Core 以 `--spring.profiles.active=mysql` 运行于 `127.0.0.1:8281`。新注册的测试用户创建两个临时原生邮箱，经 `127.0.0.1:8255` 真实 SMTP 收信，在 Core 发起同步，再调用 `GET /api/v1/mailbox/agent-inbox?page=n&pageSize=1`。结果显示每个请求的总数都是 2，按接收时间依次返回第二个邮箱的邮件、第一个邮箱的邮件和空页。

在同一隔离环境中，创建临时原生邮箱后从 Server 删除该临时邮箱，用 Core 同步两次触发真实失败。MySQL Core 只生成一条该账号当日的连接失败通知，第二个登录用户查询为空。依次提交 `READ`、`HANDLED`，重新查询仍返回 `HANDLED`。结果保存在 `backend/target/final-mysql/notification-source.log`。

含通知和 Bot 绑定的合并建库脚本在独立 MySQL 新库创建 23 张表，`notification_state` 和 `agent_key_bot_binding` 均存在。旧库重复执行 12 迁移成功，绑定表外键也验证了级联删除定义。实际 MySQL Core 在 `127.0.0.1:8283` 启动后完成绑定 Key 签发、列表查询和撤销。读取权限与禁止发信策略保持原值，列表仅返回掩码。参见 `backend/target/final-mysql/combined-fresh-summary.log` 与 `bot-migration-summary.log`。

### 合并后的 Edge 复跑

运行 `node e2e/workspace-acceptance.mjs`，输出保存在 `frontend/.tmp/final-edge-pagination.log`。Core、设置、Bots、原生邮箱生命周期、已读与搜索、两地址 All 翻页、真实 Key 访问拒绝、审批及 SMTP 送达均通过。再次使用同一 H2 环境时，已有原生地址会跳过 Agent Mail 空库断言，空状态截图保留自较早的空库运行。

通知分支合入后，使用新起的 H2、`SMAIL_ACCEPTANCE_CLEAN_DB=1` 和 `SMAIL_ACCEPTANCE_CONNECTION_FAILURE=1` 复跑。真实 `READ_FORBIDDEN` 拒绝触发安全通知，在 Edge 标记已读、已处理后刷新，状态仍保留。旧审批入口只读，Key 到期占位正确。单纯的 IMAP/SMTP 连接测试失败不会产生同步失败通知。完整输出保存在 `frontend/.tmp/final-edge-notifications.log`。

使用 `SMAIL_ACCEPTANCE_REQUIRE_BOT_BINDING=1` 复跑 Edge，验证声明绑定的只读 Key、真实逐封审计、外部来源标注和撤销。截图为 `frontend/e2e/.artifacts/workspace-acceptance/agent-mail-bound-bot.png`，日志为 `frontend/.tmp/final-edge-bot.log`。

`mvn -B -f server/pom.xml test` 输出 29 项通过，日志为 `server/target/final-server-tests.log`。在 `agent` 中执行 `python -m pytest -q` 输出 45 项和 10 个子用例通过，日志为 `frontend/.tmp/final-agent-tests.log`。

集成至 `bba19bf` 时，`npm test` 通过 17 个文件、116 项测试，`npm run build` 成功。Core 的 `mvn -B -f backend/pom.xml test package` 通过 232 项测试并完成打包。日志分别保存在 `frontend/.tmp/final-frontend-tests.log`、`frontend/.tmp/final-frontend-build.log` 和 `backend/target/final-notification-core-tests.log`。

集成至 `321e8ae` 后，`npm test` 通过 17 个文件、121 项测试，`npm run build` 成功。`mvn -B -f backend/pom.xml test` 通过 239 项测试，结果保存在 `backend/target/final-bot-core-tests.log`。前端日志使用上述路径，保留最近一次运行结果。

## 8. 2026-12-10 阶段收尾与续接计划

### 已合入

| 工作 | 集成提交 | 证据 |
| --- | --- | --- |
| Gmail 授权回跳与状态 | `ea25ad8` | 测试覆盖取消、失效状态、交换失败重试和成功后清理地址栏。真实授权见第 6 节。 |
| Agent Mail All | `84a70f2`、`dc7b93b` | 一次查询返回全局排序后的单页与总数。Edge 通过 21 封环回投递与翻页，MySQL Core 通过两地址、一页一条及越界空页。 |
| 通知与审批入口 | `bba19bf`、`a68d0b7` | MySQL Core 确认真实同步失败、账号和日期去重及状态持久化。Edge 确认 Key 拒绝通知、处理状态和唯一审批操作入口。 |
| 逐封 Key 与声明的 Bot 绑定 | `0824e2b`、`42f73ba`、`321e8ae` | Edge 使用签发的只读 Key 真实读取原生邮件并核对掩码，MySQL 确认绑定持久化与权限不变。 |
| 视觉规范及本地回归 | `61828f0`、`5a48f83` | 源码和 Edge 计算样式检查通过。Core、Agent Mail、Bots、通知、设置、主题、原生邮箱和环回 SMTP 已运行。 |
| SQLite 客户端存储 | `36d82ef`（修复 `7c35f96`） | `fd1e17b` 复审有条件通过，修复后合入；合并树 Core 267 项通过；真实 SQLite 与 MySQL 8 全流程通过。详见下文。 |
| 通知抽屉 | `21b7054`、`475a434`、`522b7ee` | 通知从三栏页面改为 rail 铃铛打开的右侧抽屉；Edge 验收 2/2 通过（20 个检查点）。详见下文。 |

以上代码集成点为 `522b7ee`。Git 交付范围为本地 `dev/workspace-redesign-2`，`main` 位于 `0ed312e`，尚未推送 origin。

### SQLite 合入与复验

- 复审：`fd1e17b` 的独立复审结论为「有条件合入」，无阻塞项。唯一实质风险是 `findReusable` 只复用 `QUEUED/UNKNOWN` 的未绑定意图，若 Server 在提交响应里返回终态而本地落地失败，重试会新建意图并重复投递。修复提交 `7c35f96` 改为排除 `FAILED/CANCELLED`，并加上附件过期回收的 `uploader_id` 过滤、邮箱树与 SQLite 凭证屏蔽口径统一、单 Core/单写者部署约束与已知限制文档；复审条件全部满足后合入 `36d82ef`。
- 测试：合并树 `mvn test` 共 60 个测试类、267 项，0 失败 0 错误；前端 125 项通过，生产构建通过。
- 真实 SQLite（全新库）：迁移严格 v1→v2→v3，`user_version=3`、WAL、`integrity_check=ok`、外键检查 0 行、`credential` 非空 0 条、23 张表；注册、登录、创建原生邮箱、原生发信、环回 SMTP 送达（`DELIVERED`）、同步、列表、详情全部通过；同一数据库重启后不再重复迁移、历史邮件保留、同主题再发成功。证据：`C:\Users\16832\AppData\Local\Temp\smail-verify-merged\report.md`。
- 真实 MySQL 8（临时实例 `127.0.0.1:8336`，未触碰系统 3306）：新装 23 张表，`notification_state` 与 `agent_key_bot_binding` 存在；`11`、`12` 迁移各重放两次共 4 次退出码 0，表数与主键列不变、外键保留；MySQL Core（`8283`）同样跑通注册→发信→环回送达→同步→列表与详情。
- 未落地：SQLite 的上游凭证服务端委托、系统钥匙串与登录令牌引用、历史时间字段的全局 UTC 归一化；「邮件已落地但响应丢失后带原附件重试返回 400」按复审结论保留为已知限制。`01_schema.sql` 硬编码 `USE smartmail`，对其它测试库执行需派生副本，属既有行为。

### 通知抽屉改造

- 按 `docs/design/workspace-ia.md` 第 7 节实现：rail 底部铃铛（可访问的开关按钮、99+ 角标）打开约 400px 的右侧抽屉；遮罩只覆盖内容区、不覆盖 rail，铃铛在打开时仍可再次点击收起；Esc、遮罩、再次点铃铛均可关闭。
- 单列三段：头部标题/关闭/横向滚动分类 chips；紧凑列表（图标、标题、摘要、相对时间、未读点）与条目原地展开的详情和审批操作；滚动到底按需加载下一页。审批只在抽屉内完成，Agent Mail 与 Bots 不再提供第二处审批。
- 深链 `/mail/notifications` 打开抽屉但不切换空间，URL 落回最近工作台路径，关闭后仍在原空间；`AccessControlDialog` 的入口改为直接打开抽屉。
- 视觉：加载骨架使用纯色 `var(--bg-hover)` 加 opacity 脉冲，不使用渐变；源码与运行时视觉审计（无写死色值、无渐变、强调色只用于主操作/焦点/未读点）通过。
- 真实 Edge 验收：在 `522b7ee` 上完整脚本 2/2 退出码 0（36.8 s / 34.2 s），20 个检查点全部 PASS，覆盖抽屉开关与可访问性、抽屉内驳回/批准并经环回 SMTP 真实送达、安全与访问自动已读/标为已处理/刷新保留、Key 过期占位、旧审批对话框只读入口、深链与视觉审计；无页面 JS 错误。证据：`C:\Users\16832\AppData\Local\Temp\smail-accept-merged\run2\report.md`，截图在 `...\run2\screenshots\`。
- 过程中发现并修复：首轮 `475a434` 的遮罩 `inset:0` 盖住 rail，导致抽屉打开后铃铛不可点（单元测试用 jsdom 直接触发点击，绕过了命中测试）；`ffe7ca5` 修复后复跑通过。

### 下一步

1. Owner 按第 6 节准备 Gmail OAuth 配置、QQ IMAP/SMTP 授权码和第二个 IMAP/SMTP 服务器，完成清单第 19、24 项及 V1 场景 1、2。
2. 公网互投（V1 场景 3、5）：需要公网 IP、25 端口、域名/DNS/PTR/TLS 与 SPF/DKIM/DMARC；本机环回 SMTP 与本地 `550` 不能替代公网结果。
3. 经 Owner 授权后把 `dev/workspace-redesign-2` 与 `Si-xiyu/final-sqlite` 推送到 origin 备份，再决定合并 `main`。
4. 可选排期：MCP 网关（复用现有 Key REST）、SQLite 服务端委托/钥匙串/UTC 契约；多设备同步与 Electron 包装按 CONTEXT 不在 V1 范围。
