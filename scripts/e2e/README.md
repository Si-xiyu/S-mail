# 原生邮箱本机回环联调

用于在没有公网域名时，用真实 SMail Server 进程验证 Core 的创建、入站、同步、附件、删除重试、同址重建、发信和持久化。它不是公网 Gmail/QQ 互投的替代。

## 前置

- JDK 21、Maven、Python 3.10+、MySQL 8（脚本通过 MySQL 客户端核对持久化与授权状态）。
- 已合入或可访问 `dev/server` 的 Server 实现与 `backend` 的 Core 实现。
- 本机可用端口：Core `8080`、Server HTTP `8090`、Server SMTP `2525`、Relay sink `2526`。

## 启动

```bash
# 1. 本地 SMTP sink：记录 Server 出站实际投递
python3 scripts/e2e/smtp_sink.py 2526 /tmp/smail-e2e/inbound

# 2. SMail Server（在 server/ 目录）
export SMARTMAIL_SERVER_DB_URL='jdbc:h2:file:/tmp/smail-e2e/server-db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_ON_EXIT=FALSE'
export SMARTMAIL_NATIVE_STORAGE_PATH=/tmp/smail-e2e/server-storage
export SMARTMAIL_NATIVE_MAIL_DOMAIN=smail.local
export SMARTMAIL_NATIVE_SERVER_TOKEN=e2e-server-token
export SMARTMAIL_NATIVE_SMTP_PORT=2525
export SMARTMAIL_NATIVE_DELIVERY_MODE=relay
export SMARTMAIL_NATIVE_RELAY_HOST=127.0.0.1
export SMARTMAIL_NATIVE_RELAY_PORT=2526
export SMARTMAIL_NATIVE_RELAY_STARTTLS=false
export SMARTMAIL_NATIVE_RELAY_STARTTLS_REQUIRED=false
export SMARTMAIL_NATIVE_RELAY_SSL=false
mvn -q compile org.apache.maven.plugins:maven-dependency-plugin:3.7.0:build-classpath -Dmdep.outputFile=target/cp.txt
java -cp "target/classes:$(cat target/cp.txt)" com.smartmail.server.NativeMailServerApplication

# 3. Core（在 backend/ 目录；按运行指南在专用测试库初始化 MySQL）
export SMARTMAIL_DB_URL='jdbc:mysql://127.0.0.1:3306/smartmail?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true'
export SMARTMAIL_DB_USERNAME=root
export SMARTMAIL_DB_PASSWORD=''
export SMARTMAIL_STORAGE_PATH=/tmp/smail-e2e/core-uploads
export SMARTMAIL_NATIVE_SERVER_BASE_URL=http://127.0.0.1:8090
export SMARTMAIL_NATIVE_SERVER_TOKEN=e2e-server-token
export SMARTMAIL_NATIVE_MAIL_DOMAIN=smail.local
export SMARTMAIL_AI_ENABLED=false
export SMARTMAIL_LLM_ENABLED=false
mvn -q compile org.apache.maven.plugins:maven-dependency-plugin:3.7.0:build-classpath -Dmdep.outputFile=target/cp.txt
java -cp "target/classes:$(cat target/cp.txt)" com.smartmail.SmartMailApplication \
  --spring.profiles.active=mysql --server.address=127.0.0.1
```

## 执行

在仓库根目录运行。脚本需要 Python 的 `requests` 依赖，可在 Agent 的 Python 环境执行 `python -m pip install requests`。

```bash
export CORE_BASE=http://127.0.0.1:8080/api/v1
export SERVER_BASE=http://127.0.0.1:8090
export SERVER_TOKEN=e2e-server-token
export MAIL_DOMAIN=smail.local
export SINK_DIR=/tmp/smail-e2e/inbound
# 指向本次联调的测试库，脚本会核对邮箱和审批状态
export MYSQL_CMD='/opt/homebrew/opt/mysql/bin/mysql -uroot -N -B smartmail'
python3 scripts/e2e/native_e2e.py
```

脚本会注册测试用户、创建原生邮箱、真实 SMTP 投递、Core 同步读取附件、错误/正确确认删除、验证 Server `410` 与 SMTP `550`、同址重建、旧 ID `410`、经 Relay 发信并轮询 `DELIVERED`，最后输出 JSON 证据到 `/tmp/smail-e2e/evidence.json`。删除 503 重试、进程中断和 Core 重启持久化在自动化测试与手工步骤中验证，脚本本身不注入删除失败。

## 重启持久化

Core 重启后再次登录，调用 `GET /native-mailboxes`、工作台列表和附件下载，确认 MySQL 与附件目录仍可读；旧 ID 继续返回 `410`。

## 多 Key 与审批联合验收

在集成分支（已合入 A03 Key、A04 审批、原生邮箱和 Server）上执行：

```bash
export CORE_BASE=http://127.0.0.1:8080/api/v1
export SERVER_BASE=http://127.0.0.1:8090
export SERVER_TOKEN=e2e-server-token
export MAIL_DOMAIN=smail.local
export MYSQL_CMD='/opt/homebrew/opt/mysql/bin/mysql -uroot -N -B smartmail'
python3 scripts/e2e/native_key_approval_e2e.py
```

脚本为同一原生邮箱签发只读（禁止发信）、逐封审批和直接发信三把 Key，验证：Agent 读取、禁止发信 403、逐封审批 202→批准→Server `DELIVERED`、直接发信 `DELIVERED`、单独撤销只读 Key 后其余 Key 仍可用、错误地址删除 400、正确删除撤销 2 把 Key/取消待审批、Server `410`、SMTP `550 5.1.1`、旧 Key `401`、同址重建 generation 2 和新 Key 读取。输出证据到 `/tmp/smail-e2e/full-evidence.json`。
