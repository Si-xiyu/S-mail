# 浏览器回归（API 替身）

后端 A01.3 / A03 / A04 / A05 尚未合入时，用 API 替身验证真实浏览器交互。替身只实现前端已约定的接口，不代表后端实现。

## 运行

```bash
cd frontend
npm ci
npm run test:e2e
```

`e2e/run.mjs` 会启动：

- `e2e/mock-api.mjs`：`127.0.0.1:8081`，内存中的账号、邮件、Key、审批和原生邮箱。
- Vite：`127.0.0.1:5173`，代理到替身。
- Playwright：默认使用本机 Google Chrome（`channel=chrome`）；没有 Chrome 时可设置 `E2E_CHROMIUM_EXECUTABLE` 指向 Edge/Chromium 可执行文件。

产物在 `e2e/.artifacts/`（请求日志和失败截图），已加入 `.gitignore`。

## 覆盖

工作台壳层（rail 切换空间、Core 选文件夹→打开邮件→阅读、刷新恢复、亮暗主题持久化），以及账号弹窗、QQ/自定义 IMAP 表单、连接测试、连接后同步、旧 PROJECT 重连、Key 签发、审批明细与批准、原生邮箱创建、地址不一致拒绝、完整地址确认删除及结果展示。

后端合入后，保留该用例作为前端回归，并把 `VITE_API_TARGET` 指向真实 Spring Boot，按 `docs/design/unified-inbox.md` 的清单补真实 Gmail、QQ、通用 IMAP/SMTP 和公网投递证据。
