# SmartMail 运行与部署指南

## 1. 环境要求

- **JDK**: 17+
- **Maven**: 3.8+
- **Node.js**: 18+ / npm 9+
- **Python**: 3.10+（需安装 `agent/requirements.txt`：`fastapi`、`uvicorn[standard]`、`httpx`、`pydantic`）
- **数据库**：开发模式内置 **H2** 内存数据库（无需安装 MySQL 即可运行）；生产/持久化模式支持 **MySQL 8**。

---

## 2. 一键启动（Windows）

在 `S-mail/` 根目录运行：

```powershell
# 开发模式（H2 + 自动演示数据 + 默认启用 AI 工作台）
.\start-all.ps1

# 指定自定义端口（若默认 8080/8000/5173 被系统 portproxy 或其他程序占用，脚本也会自动顺延到下一个空闲端口，例如 8081）
.\start-all.ps1 -BackendPort 8081

# MySQL 8 持久化模式
.\start-all.ps1 -Profile mysql
```

> **提示**：`start-all.ps1` 启动前会自动检测 `8000 / 8080 / 5173` 端口是否被占用（例如系统 `iphlpsvc` / `netsh portproxy` 或其他本地服务），若被占用会自动切换到下一个空闲端口并联动配置前后端代理地址。

启动后访问地址：

| 服务 / 入口 | 地址 |
| --- | --- |
| Vue 3 前端工作台 | http://127.0.0.1:5173 |
| Spring Boot 后端 | http://127.0.0.1:8080 |
| Swagger UI 在线接口文档 | http://127.0.0.1:8080/swagger-ui.html |
| Agent Plugin 健康检查 | http://127.0.0.1:8000/plugin/v1/health |

### 默认演示账号（`dev` 模式自动初始化）

| 邮箱 | 角色说明 | 密码 |
| --- | --- | --- |
| `demo@smartmail.local` | 主演示账号（含课程/项目/会议分类、附件邮件、线程、风险提示、Junk） | `Password123!` |
| `teacher@smartmail.local` | 教师发件人 | `Password123!` |
| `alice@smartmail.local` | 同学/协作联系人 | `Password123!` |

---

## 3. 分服务手动启动

### 3.1 Agent 服务（端口 8000）

```bash
cd agent
pip install -r requirements.txt
# 若后端未使用默认 8080 端口，可额外设置 SMARTMAIL_BACKEND_BASE_URL=http://127.0.0.1:8081
python -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

> **LLM 模型配置（BYOK，按用户隔离）**：无需在服务端预设 `API Key`。登录工作台后，点击右上角「设置 → AI 插件配置」，选择服务商预设（DeepSeek / 通义千问 / 硅基流动 / OpenAI / 本地 Ollama / 自定义）并填入你自己的 `API Key`，支持一键「测试连接」、「重新分析最近邮件」及「发送前 AI 智能检查」开关；并在写信弹窗与回复区提供 **AI 写邮件 / AI 润色**、收件箱顶部提供按需 **今日 AI 简报 & 待办**。密钥在后端以 AES-GCM 加密保存；未配置 Key 或调用失败时会自动降级为内置规则引擎，并在界面明确标注原因。

### 3.2 Spring Boot 后端（端口 8080）

> 在含中文目录的 Windows 路径下，推荐使用 `mvn -DskipTests package` 后执行 `java -jar`，可避免 `mvn spring-boot:run` 的 `@argfile` 路径编码问题与 PowerShell `-D` 参数拆分问题。

- **H2 开发模式（默认）**：

```powershell
cd backend
mvn -DskipTests package
# 若 8080 端口被占用，可在运行前设置 $env:SERVER_PORT="8081"
java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

- **MySQL 8 模式**：

1. 先执行建表脚本 `backend/src/main/resources/db/mysql/01_schema.sql`（可选演示数据：`02_demo_data.sql`）。
2. 通过环境变量配置数据库连接：

```bash
SMARTMAIL_DB_URL=jdbc:mysql://localhost:3306/smartmail?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true
SMARTMAIL_DB_USERNAME=root
SMARTMAIL_DB_PASSWORD=your_password
```

3. 启动：`mvn -DskipTests package` 后执行 `java -jar target/smartmail-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=mysql`

### 3.3 Vue 3 前端（端口 5173）

```bash
cd frontend
npm install
# 若后端使用了自定义端口，可设置 VITE_API_TARGET=http://127.0.0.1:8081
npm run dev
```

---

## 4. 自动化测试与构建命令

| 模块 | 命令 |
| --- | --- |
| 后端单元测试 | `cd backend && mvn clean test` |
| Agent 测试 | `cd agent && pytest -v` |
| 前端单元测试 | `cd frontend && npm run test` |
| 前端类型检查与构建 | `cd frontend && npm run build` |
