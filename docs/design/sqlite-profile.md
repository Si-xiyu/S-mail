# 客户端 SQLite 存储配置档

本文记录 Core 的 `sqlite` 存储配置档实现：它与 `mysql` 档共用同一套业务代码，只切换
数据源、建表脚本和少量 SQL 适配。产品与数据归属以
[存储架构](storage-architecture.md) 与 [项目说明](../../README.md) 为准。

## 1. 启动与配置

```bash
cd backend
mkdir -p storage
mvn -DskipTests package
SMARTMAIL_TOKEN_SECRET='<至少 16 字符的随机密钥>' \
  java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=sqlite
```

默认独立端口 `8280`，默认只绑定回环 `127.0.0.1`，默认数据库 `backend/storage/smartmail.db`。

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SMARTMAIL_SQLITE_PORT` | `8280` | 本地 Core 端口，避开 8080 的 H2/MySQL 实例 |
| `SMARTMAIL_SQLITE_BIND` | `127.0.0.1` | 默认只监听回环；需要局域网访问时必须显式配置 |
| `SMARTMAIL_SQLITE_PATH` | `./storage/smartmail.db` | 数据库文件；父目录需事先存在 |
| `SMARTMAIL_STORAGE_PATH` | `./storage/sqlite-attachments` | 本地附件目录 |
| `SMARTMAIL_TOKEN_SECRET` | 无默认值（必填） | 登录令牌与既有模型凭据加密密钥；启动时校验，禁止空值、已知默认值和少于 16 字符的密钥 |
| `SMARTMAIL_INTERNAL_TOKEN` | 空 | 与 Agent / 内部 Key 接口共享；未配置时内部接口拒绝访问 |

SQLite 档不持久化令牌正文，也不保存上游凭证；签名密钥必须由运行时提供，避免固定默认密钥
被复制到本地库或安装包。连接参数在 JDBC URL 上声明：`journal_mode=WAL`、`busy_timeout=5000`、
`foreign_keys=on`、`synchronous=NORMAL`；Hikari 连接池固定为 1，对应「客户端只有一个
写者」的约定。WAL 与外键 PRAGMA 在每条连接上生效，不能只写进建表脚本。

## 2. 建表脚本与版本

- 脚本：`backend/src/main/resources/db/sqlite/01_schema.sql`。
- 与 `db/mysql/01_schema.sql` 同表同列，按 SQLite 方言改写：
  - 自增主键 `INTEGER PRIMARY KEY AUTOINCREMENT`；
  - 布尔落为 `INTEGER 0/1`；
  - 去掉 `ENGINE`/`CHARSET`/`ON UPDATE CURRENT_TIMESTAMP`，索引拆成独立 `CREATE INDEX`；
  - 时间列默认值写成 ISO-8601 UTC：`strftime('%Y-%m-%dT%H:%M:%f','now')`，便于 JDBC 与
    `LocalDateTime` 互转并按字符串比较；
  - `mail_provider_message.remote_key` 使用 `COLLATE BINARY`，对应 MySQL 的 `utf8mb4_bin`。
- 版本管理：`SqliteSchemaInitializer` 读取 `PRAGMA user_version`，只执行大于当前版本的脚本，
  成功后写回版本号。每个版本的建表脚本与 `user_version` 在同一个 SQLite 事务内提交，任一
  语句失败整版回滚，不会留下半套表结构；脚本自身使用 `IF NOT EXISTS`，失败可安全重跑。
  不自动删库，因为草稿与 Bot 会话是本地唯一数据。
- 迁移登记：
  - v1：`db/sqlite/01_schema.sql`（核心业务表）。
  - v2：`db/mysql/11_notification_state.sql`（通知空间的状态表）。该脚本是跨方言 DDL，
    MySQL 与 SQLite 共用。独立存储分支上该资源可能尚未随通知分支合入：初始化只告警并停在
    v1，不会跳过该版本；集成树中资源存在时自动升到 v2。`NotificationSchema` 只在
    `spring.sql.init.mode=always` 的 H2 开发档执行，SQLite 档由本初始化器负责，二者不重复。
  - v3：`db/mysql/12_agent_key_bot_binding.sql`（可选 Key → 内置 Bot 绑定）。集成树已提供
    跨方言版本，本分支不修改该文件；独立存储分支上资源缺失时停在 v2，集成树中资源存在时
    升到 v3。
  - v4：`db/sqlite/04_agent_trigger.sql`（收信/定时触发器的 `agent_trigger` 表）。使用
    SQLite 方言（`INTEGER PRIMARY KEY AUTOINCREMENT`），不再复用 MySQL 自增语法；全新库由
    `01_schema.sql` 直接建表，旧库由本迁移补齐，二者均为 `IF NOT EXISTS`，可安全重跑。

## 3. 运行时 SQL 适配

业务 Service 不按存储分支；差异集中在 `StorageDialect`、`StorageDatabaseConfig` 与两个
Mapper XML：

| 差异 | MySQL / H2(MODE=MySQL) | SQLite |
| --- | --- | --- |
| 行锁 | `SELECT ... FOR UPDATE` | 单写者事务串行化，去掉该子句 |
| 账号 upsert | `ON DUPLICATE KEY UPDATE` | `ON CONFLICT(...) DO UPDATE` |
| 精确文件夹大小写 | `CAST(folder AS BINARY(255))` | 默认 `BINARY` 排序规则，直接等值 |
| 时间读取 | `getTimestamp` | 统一 `getObject(..., LocalDateTime.class)` |

MyBatis 通过 `DatabaseIdProvider` 选择方言分支（H2 复用 `mysql` 分支）；JdbcTemplate
仓库通过 `StorageDialect.forUpdateClause()` 拼接。这些都属于存储适配，不是业务分支。

## 4. 发信事务边界

发信事务按 **Provider 行为** 选择，不按存储 profile 分支：

- **Gmail / IMAP 等连接邮箱**：保留原有单事务行为。在发信事务内重新锁定并读取最新账号
  （`require(..., lock=true)`）后再组装、绑定、提交与写映射，失败整体回滚，避免用事务外
  的旧快照发信。
- **原生邮箱（NATIVE）**：拆成三段边界，并用按账号的有界互斥（固定条纹锁）覆盖
  「占用附件 → 远端提交 → 本地落地」全流程。
  1. **意图与占用**：拿到互斥后重新读取最新账号；重复附件 ID 在远程提交前直接拒绝；
     原生邮箱用 `UPLOADED→CLAIMED` 条件更新原子占用每个待发附件，再重验邮箱生命周期。
     占用超过 15 分钟的 `CLAIMED` 行在后续 claim/删除入口回收为 `UPLOADED`，防止崩溃后
     永久占用；回收只作用于当前用户自己的附件，他人的在途占用不会被无关请求回收。
  2. **投递**：`NativeSubmissionRepository` 在独立事务（`REQUIRES_NEW`）中先落库
     submission 意图，网络提交期间不持有本地数据库事务；失败或结果未知时释放本次附件占用。
     `findReusable` 只复用 `mail_id IS NULL` 的未绑定意图：同一意图可恢复，已绑定后的
     独立发送即使内容相同也会创建新意图。复用条件是
     `status NOT IN ('FAILED','CANCELLED')`：只有 FAILED/CANCELLED 才允许新建意图；
     DELIVERED 等终态说明 Server 可能已经投递，必须复用同一 Idempotency-Key 由 Server
     幂等去重，否则本地落地失败后的重试会重复投递。
  3. **本地落地**：短事务内锁定并重读账号与原生邮箱行，重验 `ACTIVE` 与 revision 后才
     按已存在的 Provider 映射对账；同一远端 submission 已落地时返回既有本地邮件并释放
     多余占用，否则写入本地邮件、已占用附件、`SENT` 条目、收件人、映射与账号 revision。
     删除/重建与并发对账因此不会插入过期的 `SENT` 或重复落地。`afterSend` 的 `bindMail`
     加入该事务，不再 `REQUIRES_NEW`。

附件删除先对 `UPLOADED` 行做条件删除，只有真正删掉行（返回 1）才删除文件；并发 claim
成功后条件删除返回 0，文件保持不动。`discardPendingForUser`/`removePending` 都在事务内
执行，文件删除失败会回滚数据库行，避免留下指向已删文件的记录。

这样单写者 SQLite 连接池（1 条连接）不会在等待第二条连接时死锁，MySQL/H2 的连接邮箱路径
保持原有事务语义。原生发信失败重试的幂等依据是 `native_submission` 未绑定意图与同一
Idempotency-Key，而不是外层事务。

## 5. 凭证边界与未落地契约

设计约定上游凭证只由服务端保管。当前实现的可验证安全子集：

- `sqlite` 档下 `AccountRepository.bind` 拒绝写入任何非空上游密钥，抛出 `409`；
  `mail_account.credential` 保持 `NULL`。
- 旧库残留的 `credential` 值在读取时被屏蔽：`accounts()` 返回 `secret = NULL`，
  账号列表不显示为已连接，定时同步的 `due()` 不再选中这些历史行，避免旧凭证被读出或复用。
  邮箱树的 `connected/status` 使用同一口径：SQLite 档下非 NATIVE 账号即使残留 `credential`
  也一律显示为断开（`connected=false`、`status=DISCONNECTED`），NATIVE 账号仍按
  `native_status` 展示。MySQL/H2 保持原有行为。
- Gmail OAuth 回调与 IMAP/SMTP 连接仍走既有服务端代码，但本地 SQLite 不会落盘凭证；
  `AccountController` / `GmailProvider` 未改动。
- 连通性检查、真实 Gmail/QQ 收发未在本地 SQLite 上执行，也不在本工作包声称已执行。

**部署约束：一个 SQLite 数据库文件只允许单 Core、单写者进程。** 本档的默认回环绑定、
Hikari 单连接、`busy_timeout` 与写事务模型都建立在这一前提上；原生发信的互斥是进程内
条纹锁（`NativeSendMutex`），多进程或多实例共享同一文件时既不生效，也无法保证发信幂等
重试与附件占用的边界。如需多实例部署，必须改用 MySQL 档。

**已知限制（本次不修，留作后续）：**

1. 邮件已在 Server 落地但响应丢失时，用户携带原 `pendingAttachmentIds` 重试会因附件已是
   `BOUND` 而得到 400；需要重新上传附件后再发送。

**尚未有契约、因此没有实现的部分：**

1. **服务端委托**：客户端如何把 Gmail/IMAP/SMTP 操作委托给服务端、凭据如何按请求换取，
   目前没有 API 契约。`sqlite` 档不会尝试用本地密钥连接上游。
2. **系统钥匙串**：客户端登录令牌/凭据引用的钥匙串读写没有抽象与接口，本档尚未接入。
3. 因此，本地 SQLite 目前只支持站内登录、本地投递、原生邮箱缓存同步（服务端地址由
   `SMARTMAIL_NATIVE_*` 指向）以及无需上游凭据的本地邮件路径。

## 6. 集成验证

自动化（`backend/`）：

- `mvn -o test`：245 个测试全部通过，其中新增
  `SqliteProfileIntegrationTest`（7 项）、`SqliteCredentialBoundaryTest`（2 项）、
  `SqliteSchemaInitializerTest`（4 项）、`SqliteSecurityGuardTest`（2 项）与
  `SqliteNativeSendIntegrationTest`（13 项）。
- `SqliteProfileIntegrationTest` 覆盖：真实 schema 初始化、WAL、外键、UTC 默认时间、
  注册/登录、站内本地投递、列表、详情、原生邮箱缓存同步（进程内 `NativeServerStub`，
  不访问真实上游）、JSON 文本、`AUTOINCREMENT` 生成 ID、窗口函数、读写一致性、
  精确文件夹大小写、`FOR UPDATE` 兼容查询、SQLite 下历史 credential 账号在邮箱树中显示断开。
- `SqliteNativeSendIntegrationTest` 覆盖：Hikari 连接池为 1、原生邮箱真实发信与投递状态、
  响应丢失后的同 Idempotency-Key 重试只恢复未绑定意图、Server 提交响应即终态 `DELIVERED`
  且本地落地失败后重试仍复用同 Idempotency-Key 且只投递一次、`FAILED` 意图重试创建新意图、
  绑定完成后的独立同内容请求创建新意图、同账号并发被有界互斥串行化后不重复落地、落地前
  邮箱被删除/状态变化时拒绝插入 `SENT`；重复附件 ID 在远程提交前被拒绝；同一附件并发提交
  只有一个成功占用；删除已 CLAIMED 附件被拒绝且文件保留，过期 CLAIMED 可回收后删除；
  过期 CLAIMED 只由上传者本人触发回收，他人 claim/删除不回收。SMail Server 由进程内替身提供。
- `SqliteCredentialBoundaryTest` 覆盖：拒绝上游密钥、凭证列保持 `NULL`、SQLite upsert 分支、
  旧 credential 残留读取时被屏蔽。
- `SqliteSchemaInitializerTest` 覆盖：通知迁移 v2、可选 Bot 绑定 v3 与触发引擎 v4 资源存在时
  执行且可幂等重跑；资源缺失时停在上一版本；迁移语句失败时整版回滚。
- `SqliteSecurityGuardTest` 覆盖：空值、过短或已知默认签名密钥被拒绝。

真启动（`mvn clean package` 后的 jar，端口 8280，独立数据库文件）已实际执行：

- 不提供 `SMARTMAIL_TOKEN_SECRET` 时启动被 `SqliteSecurityGuard` 拒绝，日志明确报错；
  提供运行时随机密钥后健康检查 `UP`。
- 监听地址为 `127.0.0.1:8280`，未绑定到非回环地址。
- 独立分支上 schema 迁移到版本 1（21 张业务表；通知迁移资源缺失时告警并停在 v1），
  注册/登录、向本地注册用户发信、收件箱列表与详情接口均返回预期结果。
- 数据库侧确认 `journal_mode=wal`、`user_version=1`、`foreign_key_check` 为空、
  `mail_account.credential` 无非空值、生成 ID 递增。
- 原生邮箱真实发信与响应丢失重试由 `SqliteNativeSendIntegrationTest` 在独立临时库、
  单连接池下用进程内 Server 替身验证；发信只使用本地测试目标，未触碰真实 Gmail/QQ/SMTP。
- 临时放入通知分支的真实 `11_notification_state.sql` 复验时迁移升到 v2 且测试通过
  （该文件未提交；干净构建仍停在 v1）。

## 7. 已知缺口

1. **UTC 归一化未完成**：SQLite 列默认值是 UTC，但现有代码普遍用 `LocalDateTime.now()`
   写本地时间，两种来源混用。本档只保证默认值路径为 UTC，并在原生邮箱/发信意图路径显式
   使用本地时间以保持同一路径一致；全局统一 UTC 需要单独改造时间策略。
2. **缓存容量/失效与整库加密**：仍按存储架构文档列为未确定项。
3. **增量迁移**：当前登记 v1（核心表）、v2（通知状态表）、v3（可选 Bot 绑定）与 v4（触发引擎），
   后续版本按 `SqliteSchemaInitializer` 的版本列表追加；每版原子提交。v3 使用集成树已提供的
   跨方言脚本，v4 使用 SQLite 专用脚本。
4. **服务端委托与钥匙串**：如第 5 节所述，尚无契约与实现。
