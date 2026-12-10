import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { chromium } from 'playwright-core'

/**
 * 真实 Chromium 浏览器回归，后端由 e2e/mock-api.mjs 替身。
 *
 * 运行：npm run test:e2e
 * 可使用 E2E_BASE_URL 指向已启动的前端；默认由 e2e/run.mjs 启动。
 */

const baseURL = process.env.E2E_BASE_URL || 'http://127.0.0.1:5173'
const artifactDir = process.env.E2E_ARTIFACT_DIR || 'e2e/.artifacts'
fs.mkdirSync(artifactDir, { recursive: true })
const logFile = path.join(artifactDir, 'requests.log')

const mockURL = process.env.E2E_MOCK_URL || 'http://127.0.0.1:8081'
await fetch(`${mockURL}/__reset`)

const launchOptions = process.env.E2E_CHROMIUM_EXECUTABLE
  ? { executablePath: process.env.E2E_CHROMIUM_EXECUTABLE, headless: true }
  : { channel: 'chrome', headless: true }

const browser = await chromium.launch(launchOptions)
const context = await browser.newContext({ viewport: { width: 1440, height: 960 } })
await context.addInitScript(() => {
  localStorage.setItem('smartmail_token', 'browser-smoke-token')
})
const page = await context.newPage()
const consoleErrors = []
const badApiResponses = []
page.on('console', message => {
  if (message.type() === 'error' && !message.text().includes('Failed to load resource')) {
    consoleErrors.push(message.text())
  }
})
page.on('pageerror', error => consoleErrors.push(`pageerror: ${error.message}`))
page.on('response', response => {
  if (response.url().includes('/api/') && response.status() >= 400) {
    badApiResponses.push(`${response.status()} ${response.url()}`)
  }
})

const dialog = () => page.locator('.el-dialog:visible').last()

const step = async (name, fn) => {
  try {
    await fn()
    console.log(`PASS ${name}`)
  } catch (error) {
    console.error(`FAIL ${name}`)
    await page.screenshot({
      path: path.join(artifactDir, `failure-${name.replaceAll(' ', '-')}.png`),
      fullPage: true
    })
    throw error
  }
}

try {
  await page.goto(`${baseURL}/mail`, { waitUntil: 'networkidle' })

  await step('loads workbench rail and mailbox scope', async () => {
    await page.getByRole('navigation', { name: '工作台导航' }).waitFor()
    await page.locator('.account-address', { hasText: 'writer@qq.com' }).waitFor()
    await page.getByRole('button', { name: '邮箱账号', exact: true }).waitFor()
  })

  await step('renders account tree unread badges and non-standard folders', async () => {
    const writer = page.locator('.account-row', { hasText: 'writer@qq.com' })
    await writer.locator('.account-unread', { hasText: '1' }).waitFor()
    await page.getByRole('button', { name: /QQ邮件订阅/ }).click()
    await page.getByText('订阅周报').waitFor()
    assert.match(decodeURIComponent(page.url()), /\/mail\/core\/1\/QQ邮件订阅$/)
    await page.getByRole('button', { name: /收件箱/ }).click()
    await page.locator('.mail-row', { hasText: '季度复盘' }).waitFor()
  })

  await step('switches between rail spaces', async () => {
    await page.getByRole('link', { name: 'Bots' }).click()
    await page.getByText('会话存储与接口准备好后在此接入。').waitFor()
    await page.getByRole('link', { name: 'Agent Mail' }).click()
    await page.getByText('地址树与筛选将在后续任务接入。').waitFor()
    await page.getByRole('link', { name: 'Core' }).click()
    await page.locator('.account-address', { hasText: 'writer@qq.com' }).waitFor()
  })

  await step('selects a folder, opens a mail and reads it', async () => {
    await page.getByRole('button', { name: '已发送' }).click()
    await page.getByText('已发送测试').waitFor()
    await page.getByRole('button', { name: '收件箱' }).click()
    const row = page.locator('.mail-row', { hasText: '季度复盘' })
    await row.waitFor()
    await row.click()
    await page.getByRole('heading', { name: '季度复盘' }).waitFor()
    await page.locator('.drawer-content article.body', { hasText: '请查收本季度复盘。' }).waitFor()
    assert.match(page.url(), /\/mail\/core\/1\/INBOX\/21$/)
  })

  await step('restores folder and selected mail after reload', async () => {
    await page.reload({ waitUntil: 'networkidle' })
    await page.getByRole('heading', { name: '季度复盘' }).waitFor()
    await page.getByRole('button', { name: '收件箱' }).waitFor()
    assert.match(page.url(), /\/mail\/core\/1\/INBOX\/21$/)
  })

  await step('switches and persists the dark theme', async () => {
    await page.getByRole('button', { name: /^主题：/ }).click()
    assert.equal(await page.locator('html').getAttribute('data-theme'), 'dark')
    await page.reload({ waitUntil: 'networkidle' })
    await page.getByRole('heading', { name: '季度复盘' }).waitFor()
    assert.equal(await page.locator('html').getAttribute('data-theme'), 'dark')
    await page.getByRole('button', { name: /^主题：/ }).click()
    assert.equal(await page.locator('html').getAttribute('data-theme'), 'light')
  })

  await step('opens account dialog and lists sources', async () => {
    await page.getByRole('button', { name: '邮箱账号', exact: true }).click()
    await dialog().getByText('writer@qq.com').waitFor()
    await dialog().getByText('owner@gmail.com').waitFor()
    await dialog().getByText('QQ 邮箱 · 已连接').waitFor()
    await dialog().getByText('Gmail · 已连接').waitFor()
  })

  await step('tests custom IMAP/SMTP connection', async () => {
    await dialog().getByRole('button', { name: '自定义 IMAP / SMTP' }).click()
    await dialog().locator('input[type="email"]').fill('agent@example.com')
    await dialog().locator('input[type="password"]').fill('browser-secret')
    await dialog().locator('input[placeholder="imap.example.com"]').fill('imap.example.com')
    await dialog().locator('input[placeholder="smtp.example.com"]').fill('smtp.example.com')
    await dialog().getByRole('button', { name: '测试连接' }).click()
    await dialog().getByText('IMAP 登录成功').waitFor()
    await dialog().getByText('SMTP 登录成功').waitFor()
    await dialog().getByText('发现文件夹').waitFor()
  })

  await step('connects custom IMAP/SMTP, syncs and refreshes account list', async () => {
    await dialog().getByRole('button', { name: '连接并同步' }).click()
    await dialog().getByText('agent@example.com').waitFor()
    await dialog().getByText('同步完成，导入 2 封邮件').waitFor()
  })

  await step('restores the legacy PROJECT reconnect form and payload', async () => {
    const row = dialog().locator('.account-row', { hasText: 'project@smail.local' })
    await row.getByRole('button', { name: '重新连接' }).click()
    await dialog().getByText('项目邮箱沿用部署配置中的邮件服务器').waitFor()
    await dialog().locator('input[type="password"]').fill('project-secret')
    await dialog().getByRole('button', { name: '连接邮箱' }).click()
    await row.getByText('同步完成，导入 2 封邮件').waitFor()
  })

  await step('closes account dialog', async () => {
    await dialog().locator('.el-dialog__headerbtn').click()
    await dialog().waitFor({ state: 'hidden' })
  })

  await step('issues a second key with direct-send permission', async () => {
    await page.getByRole('button', { name: 'Key 与发信审批' }).click()
    await dialog().getByText('review-agent').waitFor()
    await dialog().locator('input[placeholder="例如 review-agent"]').fill('browser-agent')
    await dialog().locator('input[type="radio"][value="ALLOWED"]').check()
    await dialog().getByRole('button', { name: '签发 Key' }).click()
    await dialog().getByText('smk_ef56_full_secret_browser').waitFor()
    await dialog().getByText('关闭后无法再次查看').waitFor()
  })

  await step('shows and approves a concrete pending mail', async () => {
    await dialog().getByRole('tab', { name: /发信审批/ }).click()
    await dialog().getByText('季度复盘').waitFor()
    await dialog().getByText('alice@example.com').waitFor()
    await dialog().getByRole('button', { name: '查看详情' }).click()
    await dialog().getByText('请查收本季度复盘。').waitFor()
    await dialog().getByText('report.pdf').waitFor()
    await dialog().locator('.approval-toolbar select').first().selectOption('ALL')
    await dialog().locator('.approval-title', { hasText: '季度复盘' }).waitFor()
    await dialog().getByRole('button', { name: '批准并发送' }).click()
    await dialog().locator('.status-chip', { hasText: '已发送' }).waitFor()
  })

  await step('closes access dialog', async () => {
    await dialog().locator('.el-dialog__headerbtn').click()
    await dialog().waitFor({ state: 'hidden' })
  })

  await step('creates a native mailbox without third-party binding', async () => {
    await page.getByRole('button', { name: '原生邮箱', exact: true }).click()
    await dialog().getByText('review@smail.local').waitFor()
    await dialog().locator('input[aria-label="原生邮箱地址前缀"]').fill('browser')
    await dialog().locator('input[placeholder="例如 Review Agent"]').fill('Browser Agent')
    await dialog().getByRole('button', { name: '创建邮箱' }).click()
    await dialog().getByText('browser@smail.local').waitFor()
  })

  await step('rejects a mismatched delete confirmation', async () => {
    const row = dialog().locator('.mailbox-card', { hasText: 'review@smail.local' })
    await row.getByRole('button', { name: '永久删除' }).click()
    await row.locator('input[aria-label="确认删除 review@smail.local"]').fill('wrong@smail.local')
    await row.getByRole('button', { name: '确认永久删除' }).click()
    await dialog().getByText('输入的完整地址与待删除邮箱不一致').waitFor()
  })

  await step('permanently deletes with exact address and shows result', async () => {
    const row = dialog().locator('.mailbox-card', { hasText: 'review@smail.local' })
    await row.locator('input[aria-label="确认删除 review@smail.local"]').fill('review@smail.local')
    await row.getByRole('button', { name: '确认永久删除' }).click()
    await dialog().getByText('删除结果').waitFor()
    await dialog().getByText('已撤销 Key：2 把').waitFor()
    await dialog().getByText('已取消待审批：1 条').waitFor()
    await dialog().getByText('已清除邮件：7 封').waitFor()
  })

  await page.screenshot({ path: path.join(artifactDir, 'final.png'), fullPage: true })
  const log = fs.readFileSync(logFile, 'utf8')
  assert.match(log, /POST \/api\/v1\/mail-accounts\/test/)
  assert.match(log, /POST \/api\/v1\/mail-accounts /)
  assert.match(log, /POST \/api\/v1\/mail-accounts\/\d+\/sync/)
  assert.match(log, /POST \/api\/v1\/mailboxes\/ACCOUNT\/1\/agent-keys/)
  assert.match(log, /GET \/api\/v1\/agent\/approvals\/req-5/)
  assert.match(log, /POST \/api\/v1\/agent\/approvals\/req-5\/approve/)
  assert.match(log, /POST \/api\/v1\/native-mailboxes /)
  assert.match(log, /DELETE \/api\/v1\/native-mailboxes\/12/)
  assert.equal(badApiResponses.length, 0, `bad api responses: ${badApiResponses.join(' | ')}`)
  assert.equal(consoleErrors.length, 0, `console errors: ${consoleErrors.join(' | ')}`)
  console.log('PASS all browser smoke assertions')
} finally {
  await browser.close()
}
