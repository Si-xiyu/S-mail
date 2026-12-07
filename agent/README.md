# SMail 内置 Agent

这是 SMail 内置 Agent 的 FastAPI 服务，提供自动邮件分析、写作和润色、发送前检查、每日简报和邮件助手。业务后端负责权限和持久化，Agent 通过后端内部 API 获取授权的上下文。接口表见 [Agent Plugin API](../docs/api/agent-plugin-api.md)。外部 Agent 使用 Core 提供的统一入口，见 [CONTEXT.md](../CONTEXT.md)。

## 启动与验证

在 `agent/` 目录创建并激活 Python 3.10+ 的虚拟环境，再运行：

```bash
python -m pip install -r requirements.txt
python -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

`GET /health` 检查进程，`GET /plugin/v1/health` 查看插件能力。运行测试前在同一虚拟环境安装 `pytest`，执行 `python -m pytest -q`。完整工作台启动见 [运行与部署指南](../RUNNING_GUIDE.md)。

## 配置

| 环境变量 | 用途 |
| --- | --- |
| `SMARTMAIL_BACKEND_BASE_URL` | 业务后端地址，本地默认 `http://localhost:8080` |
| `SMARTMAIL_INTERNAL_TOKEN` | Agent 访问后端内部接口的令牌，与后端一致 |
| `SMARTMAIL_AGENT_PLUGIN_TOKEN` | 后端访问插件接口的令牌，与后端一致 |
| `SMARTMAIL_AGENT_REQUIRE_PLUGIN_TOKEN` | 插件写请求及模型连接测试的认证开关，默认 `true` |
| `SMARTMAIL_AGENT_MOCK_ON_TOOL_ERROR` | 后端工具客户端错误时的模拟配置，默认 `false` |
| `SMARTMAIL_AGENT_TIMEOUT_SECONDS`、`SMARTMAIL_LLM_TIMEOUT_SECONDS` | 分别控制内部工具调用与模型请求超时 |
| `SMARTMAIL_LLM_PROVIDER`、`SMARTMAIL_LLM_BASE_URL`、`SMARTMAIL_LLM_MODEL`、`SMARTMAIL_LLM_API_KEY` | 支持对应调用路径的模型默认配置。工作台的个人模型配置由后端随请求传入 |

环境变量在启动进程前加载。线上把 Agent 放在服务端网络，开发默认令牌由部署配置覆盖。验证邮件助手时检查工具结果中的 `source` 与响应的 `mode`，区分真实后端检索、规则回退和模拟结果。
