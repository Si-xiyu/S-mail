import assert from 'node:assert/strict'
import { mkdir, readdir, readFile } from 'node:fs/promises'
import { createConnection } from 'node:net'
import { join } from 'node:path'
import { createInterface } from 'node:readline'
import { setTimeout } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright-core'

const base = new URL(process.env.SMAIL_ACCEPTANCE_URL || 'http://127.0.0.1:5187')
assert.match(base.origin, /^http:\/\/(?:localhost|127\.0\.0\.1):\d+$/, 'Use an isolated local Core and Server')
const artifacts = new URL('./.artifacts/workspace-acceptance/', import.meta.url)
await mkdir(artifacts, { recursive: true })
const snap = (page, name) => page.screenshot({ path: fileURLToPath(new URL(name + '.png', artifacts)) })

// 验收第 22/23 项：用渲染后的计算样式做 DENY 检查，不只依赖源码 grep。
const LEGACY_PURPLE = [
  'rgb(79, 70, 229)', 'rgb(124, 58, 237)', 'rgb(139, 92, 246)',
  'rgb(99, 102, 241)', 'rgb(67, 56, 202)', 'rgb(49, 46, 129)', 'rgb(91, 33, 182)'
]

async function denyVisualViolations(page, scopeSelector, allowedAccentSelectors, label) {
  const offenders = await page.evaluate(({ scopeSelector, allowedAccentSelectors, legacyPurple }) => {
    const resolveColor = value => {
      const probe = document.createElement('span')
      probe.style.color = value
      document.body.appendChild(probe)
      const resolved = getComputedStyle(probe).color
      probe.remove()
      return resolved
    }
    const accent = resolveColor('var(--accent)')
    const accentSoft = resolveColor('var(--accent-soft)')
    const scope = document.querySelector(scopeSelector)
    if (!scope) return [{ why: 'scope not found', detail: scopeSelector }]
    const colorProperties = [
      'color', 'backgroundColor', 'borderTopColor', 'borderRightColor',
      'borderBottomColor', 'borderLeftColor', 'outlineColor', 'textDecorationColor'
    ]
    const found = []
    for (const element of [scope, ...scope.querySelectorAll('*')]) {
      const style = getComputedStyle(element)
      if (style.display === 'none' || style.visibility === 'hidden') continue
      const allowed = allowedAccentSelectors.some(selector =>
        element.matches(selector) || element.closest(selector))
      const painted = colorProperties.filter(property =>
        style[property] === accent || style[property] === accentSoft)
      if (painted.length && !allowed) {
        found.push({
          why: 'accent outside primary action/focus/unread dot',
          tag: element.tagName.toLowerCase(),
          className: String(element.className || '').slice(0, 80),
          properties: painted
        })
      }
      if (/gradient/i.test(style.backgroundImage)) {
        found.push({ why: 'gradient', tag: element.tagName.toLowerCase(), className: String(element.className || '').slice(0, 80) })
      }
      if (legacyPurple.includes(style.color) || legacyPurple.includes(style.backgroundColor)) {
        found.push({ why: 'legacy purple', tag: element.tagName.toLowerCase(), className: String(element.className || '').slice(0, 80) })
      }
    }
    return found
  }, { scopeSelector, allowedAccentSelectors, legacyPurple: LEGACY_PURPLE })
  assert.deepEqual(offenders, [], `Visual DENY (${label}): ${JSON.stringify(offenders, null, 2)}`)
}

async function denyForbiddenControls(page, label) {
  const findings = await page.evaluate(() => {
    const emoji = /[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}]/u
    const found = []
    for (const element of document.querySelectorAll('button, nav, [role="tab"]')) {
      const style = getComputedStyle(element)
      if (style.display === 'none' || style.visibility === 'hidden') continue
      if (emoji.test(element.textContent || '')) {
        found.push({ why: 'emoji as icon', text: (element.textContent || '').trim().slice(0, 40) })
      }
    }
    for (const element of document.querySelectorAll('.send-button, .send-btn, .primary-button, .primary-btn')) {
      const style = getComputedStyle(element)
      if (style.display === 'none' || style.visibility === 'hidden' || !element.offsetHeight) continue
      const radius = Number.parseFloat(style.borderTopLeftRadius)
      if (Number.isFinite(radius) && radius >= element.offsetHeight / 2) {
        found.push({ why: 'pill primary button', className: String(element.className || '') })
      }
    }
    return found
  })
  assert.deepEqual(findings, [], `Control DENY (${label}): ${JSON.stringify(findings, null, 2)}`)
}

// 源码级证据：验收第 22 项与本次确认的强调色边界，不依赖当前被验收端口服务的是哪个分支。
const SOURCE_ROOT = fileURLToPath(new URL('../src/', import.meta.url))
const LEGACY_PURPLE_SOURCE = /#(?:4f46e5|7c3aed|8b5cf6|6366f1|4338ca|312e81|5b21b6)\b/i
const ACCENT_SCOPE = {
  'views/bots/BotConversation.vue': ['.send-button', '.primary-button', 'textarea:focus'],
  'views/bots/BotListPanel.vue': [],
  'views/bots/BotSessionList.vue': [],
  'views/bots/BotMessageBubble.vue': [],
  'components/AppRail.vue': [],
  'components/AccessControlDialog.vue': ['.primary-btn.approve-btn'],
  'components/ComposeDialog.vue': ['.send-btn'],
  'components/ImapSmtpConnectForm.vue': [],
  'components/MailAccountsDialog.vue': [],
  'components/MailDetailDrawer.vue': ['.send-button'],
  'components/MailboxTree.vue': [':focus-visible'],
  'components/MailList.vue': ['.unread-dot', ':focus-visible', ':focus-within'],
  'components/DailyBriefingCard.vue': [],
  'components/NativeMailboxDialog.vue': [],
  'components/PreSendCheckModal.vue': [],
  'components/SettingsDialog.vue': [],
  'pages/LoginPage.vue': [],
  'pages/SettingsPage.vue': [':focus-visible'],
  'views/agent-mail/AgentMailEmptyState.vue': ['.empty-actions .primary'],
  'views/agent-mail/AgentMailList.vue': ['.unread-dot', ':focus-visible'],
  'views/agent-mail/AgentMailSidebar.vue': [],
  'views/notifications/NotificationDetail.vue': ['.primary-btn'],
  'components/NotificationsDrawer.vue': ['.unread-dot', '.drawer-item.highlighted'],
  'stores/notificationCenter.ts': []
}
// 已无引用的旧全局助手抽屉，不参与实际渲染面的强调色统计。
const DEAD_SOURCE = new Set(['components/GlobalAgentDrawer.vue'])

async function listSourceFiles(dir) {
  const entries = await readdir(dir, { withFileTypes: true })
  const files = []
  for (const entry of entries) {
    if (entry.name === '__tests__' || entry.name.startsWith('.')) continue
    const path = join(dir, entry.name)
    if (entry.isDirectory()) files.push(...await listSourceFiles(path))
    else if (/\.(vue|ts)$/.test(entry.name)) files.push(path)
  }
  return files
}

async function auditVisualSource() {
  const failures = []
  const remaining = new Map()
  for (const file of await listSourceFiles(SOURCE_ROOT)) {
    const relative = file.slice(SOURCE_ROOT.length).replace(/\\/g, '/')
    const text = await readFile(file, 'utf8')
    const style = relative.endsWith('.vue')
      ? [...text.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)].map(match => match[1]).join('\n')
      : ''
    if (relative.endsWith('.vue')) {
      const colors = text.match(/#[0-9a-fA-F]{3,8}\b|\brgba?\(|\bhsla?\(/g)
      if (colors) failures.push(`${relative}: hardcoded color ${colors[0]}`)
      if (/linear-gradient|radial-gradient|conic-gradient/i.test(text)) failures.push(`${relative}: gradient`)
      const purple = text.match(LEGACY_PURPLE_SOURCE)
      if (purple) failures.push(`${relative}: legacy purple ${purple[0]}`)
      const emoji = text.match(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}]/u)
      if (emoji) failures.push(`${relative}: emoji ${emoji[0]}`)
      for (const [, selector, body] of style.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
        if (!/border-radius:\s*(?:999|9999|100%|50%)/.test(body)) continue
        if (!/(send|primary|approve)/i.test(selector)) continue
        failures.push(`${relative}: pill primary button ${selector.trim()}`)
      }
      for (const [, selector, body] of style.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
        if (!/var\(--accent(?:-soft)?\)/.test(body)) continue
        if (/accent-color:\s*var\(--accent\)/.test(body)) continue
        if (DEAD_SOURCE.has(relative)) continue
        const normalized = selector.trim().replace(/\s+/g, ' ')
        const allowed = ACCENT_SCOPE[relative]
        if (!allowed) {
          remaining.set(relative, (remaining.get(relative) || 0) + 1)
          continue
        }
        if (!allowed.some(pattern => normalized.includes(pattern))) {
          failures.push(`${relative}: accent outside allowed control (${normalized})`)
        }
      }
    }
  }
  assert.deepEqual(failures, [], `Visual source DENY:\n${failures.join('\n')}`)
  const counts = [...remaining.entries()].map(([file, count]) => `${file} (${count})`)
  console.log(`Visual source: item 22 and fixed-scope item 23 passed; remaining accent usages: ${counts.join(', ') || 'none'}`)
}


async function receiveLocalMail(address, subject) {
  assert.match(address, /^[a-z0-9-]+@smail\.local$/)
  const socket = createConnection({ host: '127.0.0.1', port: Number(process.env.SMAIL_ACCEPTANCE_SMTP_PORT || 8255) })
  socket.setTimeout(8000, () => socket.destroy(new Error('Local SMTP timeout')))
  const lines = createInterface({ input: socket })[Symbol.asyncIterator]()
  const expectStatus = async (code, command) => {
    if (command) socket.write(command + '\r\n')
    let reply
    do {
      reply = await lines.next()
      assert.equal(reply.done, false, 'SMTP connection closed before response')
    } while (reply.value.charAt(3) === '-')
    assert.equal(Number(reply.value.slice(0, 3)), code, reply.value)
  }
  try {
    await expectStatus(220)
    await expectStatus(250, 'EHLO localhost')
    await expectStatus(250, 'MAIL FROM:<acceptance@example.test>')
    await expectStatus(250, 'RCPT TO:<' + address + '>')
    await expectStatus(354, 'DATA')
    await expectStatus(250, [
      'From: acceptance@example.test', 'To: ' + address, 'Subject: ' + subject,
      'Date: ' + new Date().toUTCString(), '', 'Workspace acceptance', '.'
    ].join('\r\n'))
    await expectStatus(221, 'QUIT')
  } finally {
    socket.destroy()
  }
}

const runtimeVisual = process.env.SMAIL_ACCEPTANCE_RUNTIME_VISUAL !== '0'
await auditVisualSource()
if (process.env.SMAIL_ACCEPTANCE_SOURCE_ONLY === '1') {
  console.log('Visual source audit completed; browser acceptance skipped by SMAIL_ACCEPTANCE_SOURCE_ONLY=1')
  process.exit(0)
}
const browser = await chromium.launch({ channel: 'msedge' })
try {
  const context = await browser.newContext()
  context.setDefaultTimeout(12000)
  const errors = []
  context.on('page', page => page.on('pageerror', err => errors.push(err.message)))
  const page = await context.newPage()
  await page.goto(base.href)
  await page.getByPlaceholder('邮箱地址').fill('demo@smartmail.local')
  await page.getByPlaceholder('密码', { exact: true }).fill('Password123!')
  await page.getByRole('button', { name: /登\s*录/ }).click()
  const rail = page.getByRole('navigation', { name: '工作台导航' })
  await rail.waitFor()
  await rail.getByRole('button', { name: '账户', exact: true }).waitFor()
  const folderTree = page.getByRole('complementary', { name: '邮箱范围' })
  await folderTree.getByText('demo-qq@qq.com', { exact: true }).waitFor()
  const demoAccount = folderTree.locator('.account-group', { hasText: 'demo-qq@qq.com' })
  const demoToggle = demoAccount.locator('.account-toggle')
  if (await demoToggle.getAttribute('aria-expanded') !== 'true') await demoToggle.click()
  await demoAccount.locator('.folder-row').first().waitFor()
  assert.deepEqual((await demoAccount.locator('.folder-row:not(.other) .folder-label').allTextContents()).sort(),
    ['收件箱', '草稿', '已发送', '已删除', '垃圾邮件', '存档'].sort())
  assert.equal(await page.getByText('合并收件箱', { exact: true }).count(), 0)
  assert.equal(await page.getByRole('button', { name: '全局助手', exact: true }).count(), 0)
  const notificationsBell = rail.getByRole('button', { name: '通知', exact: true })
  const notificationsDrawer = page.locator('.notifications-drawer')

  // 通知抽屉：rail 铃铛是开关按钮；打开后是模态对话框，Esc 与再次点铃铛都能收起。
  await notificationsBell.click()
  await notificationsDrawer.waitFor()
  assert.equal(await notificationsDrawer.getAttribute('role'), 'dialog')
  assert.equal(await notificationsDrawer.getAttribute('aria-modal'), 'true')
  assert.ok(await notificationsDrawer.getAttribute('aria-labelledby'))
  assert.deepEqual(
    (await notificationsDrawer.locator('.category-chip span:not(.chip-count)').allTextContents())
      .map(label => label.trim()),
    ['全部', '待审批发信', 'Key 即将过期', '连接或 API 失败', '自动运行失败', '安全与访问'])
  await page.keyboard.press('Escape')
  await notificationsDrawer.waitFor({ state: 'detached' })
  await notificationsBell.click()
  await notificationsDrawer.waitFor()
  await notificationsBell.click()
  await notificationsDrawer.waitFor({ state: 'detached' })
  console.log('Notifications: rail bell opens an accessible drawer; Esc and a second bell click close it')

  await demoAccount.getByRole('button', { name: /收件箱/ }).click()
  await page.waitForURL(/\/mail\/core\/\d+\/INBOX$/)
  await page.locator('.mail-list .mail-row').first().waitFor()
  await page.waitForTimeout(800)
  if (runtimeVisual) {
    await denyVisualViolations(page, 'nav[aria-label="工作台导航"]', [], 'rail')
    await denyVisualViolations(page, '.mail-list', ['.unread-dot'], 'core list')
  }
  await denyForbiddenControls(page, 'core shell')
  console.log('Visual: rail and Core list use no accent outside primary actions, focus, or unread dots ' +
    (runtimeVisual ? '(runtime and source audit)' : '(source audit; runtime check skipped)'))
  const subject = '【紧急】软件体系结构实训中期答辩与报告提交'
  await page.locator('.mail-row', { hasText: subject }).click()
  await page.getByRole('heading', { name: subject, exact: true }).waitFor()
  const coreUrl = page.url()
  await page.reload()
  await page.getByRole('heading', { name: subject, exact: true }).waitFor()
  assert.equal(page.url(), coreUrl)
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: /实训中期答辩模板\.txt/ }).click()
  assert.equal((await downloaded).suggestedFilename(), '实训中期答辩模板.txt')
  await snap(page, 'core-detail')
  console.log('Core: rail, mailbox tree, detail restoration, and attachment download passed')

  await rail.getByRole('link', { name: 'Agent Mail' }).click()
  const emptyAgentMail = page.getByRole('region', { name: '还没有 Agent 邮箱' })
  const agentMailSidebar = page.locator('.agent-sidebar')
  await emptyAgentMail.or(agentMailSidebar).first().waitFor()
  if (await emptyAgentMail.count()) {
    await snap(page, 'agent-mail-empty')
  } else {
    assert.notEqual(process.env.SMAIL_ACCEPTANCE_CLEAN_DB, '1', 'Agent Mail must start empty on a clean database')
    console.log('Agent Mail: shared database already holds native mailboxes; empty state is covered by component tests')
  }
  await page.goBack()
  await page.waitForURL(coreUrl)
  await page.goForward()
  await page.waitForURL(/\/mail\/agent-mail$/)
  await page.getByRole('link', { name: 'Bots' }).click()
  await page.getByText('SMail 助手', { exact: true }).first().waitFor()
  const createdSession = page.waitForResponse(r => r.request().method() === 'POST' && /\/bots\/[^/]+\/sessions$/.test(r.url()))
  await page.locator('.new-button').click()
  const session = (await (await createdSession).json()).data
  await page.waitForURL(new RegExp('/mail/bots/builtin-assistant/' + session.id + '$'))
  const message = '请说明如何整理邮件 ' + Date.now().toString(36)
  await page.locator('.composer textarea').fill(message)
  const sent = page.waitForResponse(r => r.request().method() === 'POST' && /\/agent\/chat$/.test(r.url()))
  await page.locator('.send-button').click()
  const response = await sent
  assert.equal(response.status(), 200)
  const reply = (await response.json()).data
  assert.equal(reply.status, 'SUCCEEDED')
  await page.locator('.session-title', { hasText: message }).waitFor()
  await page.waitForURL(new RegExp('/mail/bots/builtin-assistant/' + reply.botSessionId + '$'))
  await page.reload()
  await page.getByText(message, { exact: true }).first().waitFor()
  await page.locator('.message-row.assistant').waitFor()
  await snap(page, 'bots-conversation')
  if (runtimeVisual) {
    await denyVisualViolations(page, '.bots-space', ['.send-button', '.primary-button'], 'bots space')
  }
  await denyForbiddenControls(page, 'bots space')
  console.log('Visual: Bots selection, avatar, and user bubble no longer use accent color ' +
    (runtimeVisual ? '(runtime and source audit)' : '(source audit; runtime check skipped)'))
  const secondSession = page.waitForResponse(r => r.request().method() === 'POST' && /\/bots\/[^/]+\/sessions$/.test(r.url()))
  await page.locator('.new-button').click()
  const secondId = (await (await secondSession).json()).data.id
  await page.waitForURL(new RegExp('/mail/bots/builtin-assistant/' + secondId + '$'))
  await page.goBack()
  await page.waitForURL(new RegExp('/mail/bots/builtin-assistant/' + reply.botSessionId + '$'))
  await page.locator('.message-row.user').getByText(message, { exact: true }).waitFor()
  await page.goForward()
  await page.waitForURL(new RegExp('/mail/bots/builtin-assistant/' + secondId + '$'))
  await page.locator('.filter-tab').filter({ hasText: /^自动运行$/ }).click()
  await page.getByText('自动运行记录即将支持', { exact: false }).first().waitFor()
  assert.equal(await page.locator('.composer textarea,.new-button').count(), 0)
  await snap(page, 'bots-automatic')
  console.log('Bots: real reply, URL restoration, and read-only run filter passed')

  const popup = context.waitForEvent('page')
  await page.getByRole('button', { name: '设置', exact: true }).click()
  const settings = await popup
  const settingsNav = settings.getByRole('navigation', { name: '设置分类' })
  for (const name of ['通用', '外观', '邮箱账户', 'Agent', 'Mail Key', '通知']) {
    await settingsNav.getByRole('button', { name, exact: true }).click()
    await settings.getByRole('heading', { name, exact: true }).waitFor()
  }
  await settingsNav.getByRole('button', { name: '外观', exact: true }).click()
  const theme = settings.locator('select:has(option[value="system"])')
  await theme.selectOption('dark')
  await settings.locator('html[data-theme="dark"]').waitFor()
  await settings.reload()
  await settings.locator('html[data-theme="dark"]').waitFor()
  await settings.getByRole('heading', { name: '设置', exact: true }).waitFor()
  await snap(settings, 'settings-dark')
  await settingsNav.getByRole('button', { name: '外观', exact: true }).click()
  await theme.selectOption('light')
  await settings.locator('html[data-theme="light"]').waitFor()
  await settings.emulateMedia({ colorScheme: 'dark' })
  await theme.selectOption('system')
  await settings.locator('html[data-theme="dark"]').waitFor()
  console.log('Settings: six tabs, light and dark persistence, and system preference passed')
  await settings.getByRole('button', { name: '邮箱账户', exact: true }).click()
  await settings.getByRole('button', { name: '创建或管理原生邮箱' }).click()
  const prefix = 'edge-regression-' + Date.now().toString(36)
  const address = prefix + '@smail.local'
  const row = settings.locator('.mailbox-card', { hasText: address })
  const create = async (localPart = prefix) => {
    await settings.getByLabel('原生邮箱地址前缀').fill(localPart)
    const created = settings.waitForResponse(r => r.request().method() === 'POST' && /\/native-mailboxes$/.test(r.url()))
    await settings.getByRole('button', { name: '创建邮箱', exact: true }).click()
    const response = await created
    const body = await response.json()
    assert.ok(response.ok(), response.status() + ' ' + body.message)
    await settings.locator('.mailbox-card', { hasText: body.data.address }).waitFor()
    return body.data
  }
  await create()
  await row.getByRole('button', { name: '永久删除', exact: true }).click()
  const confirm = row.getByLabel('确认删除 ' + address)
  await confirm.fill('wrong@smail.local')
  await row.getByRole('button', { name: '确认永久删除', exact: true }).click()
  await settings.getByText(/地址与待删除邮箱不一致/).waitFor()
  await confirm.fill(address)
  const deleted = settings.waitForResponse(r => r.request().method() === 'DELETE' && /\/native-mailboxes\/\d+$/.test(r.url()))
  await row.getByRole('button', { name: '确认永久删除', exact: true }).click()
  assert.ok((await deleted).ok())
  await settings.getByRole('heading', { name: '删除结果' }).waitFor()
  await snap(settings, 'native-delete')
  await row.waitFor({ state: 'detached' })
  const rebuilt = await create()
  console.log('Native mailbox: create, reject mismatched address, delete, and recreate passed')

  const peer = await create(prefix + '-peer')
  const localSubject = 'Workspace local delivery ' + prefix
  const peerSubject = 'Workspace peer delivery ' + prefix
  await receiveLocalMail(rebuilt.address, localSubject)
  await receiveLocalMail(peer.address, peerSubject)
  const token = await page.evaluate(() => localStorage.getItem('smartmail_token'))
  assert.ok(token)
  for (const mailbox of [rebuilt, peer]) {
    const response = await context.request.post(new URL('/api/v1/native-mailboxes/' + mailbox.id + '/sync', base).href, {
      headers: { Authorization: 'Bearer ' + token }
    })
    assert.ok(response.ok(), 'Real native mailbox synchronization failed: ' + response.status())
  }
  await page.goto(new URL('/mail/core/' + rebuilt.accountId + '/INBOX', base).href)
  const unread = page.locator('.mail-row.unread', { hasText: localSubject })
  await unread.waitFor()
  const marked = page.waitForResponse(r => r.request().method() === 'PATCH' && /\/items\/\d+\/read$/.test(r.url()))
  await unread.click()
  const readResponse = await marked
  assert.ok(readResponse.ok(), `Mark read: ${readResponse.status()} ${await readResponse.text()}`)
  await page.getByRole('heading', { name: localSubject, exact: true }).waitFor()
  await unread.waitFor({ state: 'detached' })
  await page.reload()
  await page.getByRole('heading', { name: localSubject, exact: true }).waitFor()
  assert.equal(await unread.count(), 0)
  await snap(page, 'core-native-read')
  const search = page.getByRole('searchbox', { name: '搜索邮件', exact: true })
  await search.fill(localSubject)
  await search.press('Enter')
  await page.getByRole('button', { name: '清除搜索' }).waitFor()
  await page.locator('.mail-row', { hasText: localSubject }).waitFor()
  console.log('Core: local SMTP, native synchronization, and persisted unread update passed')

  await rail.getByRole('link', { name: 'Agent Mail' }).click()
  const agentList = page.getByRole('region', { name: 'Agent 邮件列表' })
  await agentList.getByText(localSubject, { exact: true }).waitFor()
  await agentList.getByText(peerSubject, { exact: true }).click()
  await page.getByRole('heading', { name: peerSubject, exact: true }).waitFor()
  await snap(page, 'agent-mail-all')
  const accountFolder = page.locator('.agent-sidebar .account-group', { hasText: peer.address })
  await accountFolder.getByRole('button', { name: /收件箱/ }).click()
  await agentList.getByText(peerSubject, { exact: true }).waitFor()
  assert.equal(await agentList.getByText(localSubject, { exact: true }).count(), 0)
  console.log('Agent Mail: native messages from two addresses and thread details passed')

  // 服务端聚合分页合入后，21 封新邮件必须跨两页返回，API 与 All 视图都不重不漏。
  const aggregationProbe = await context.request.get(
    new URL('/api/v1/mailbox/agent-inbox?page=1&pageSize=1', base).href,
    { headers: { Authorization: 'Bearer ' + token } }
  )
  if (aggregationProbe.status() === 404) {
    console.log('Agent Mail pagination: server-side aggregation API is not in this build; skipped')
  } else {
    assert.ok(aggregationProbe.ok(), 'Aggregation API probe failed: ' + aggregationProbe.status())
    const pagingPrefix = 'Paging ' + prefix + ' '
    const pagedSubjects = Array.from({ length: 21 }, (_, index) =>
      pagingPrefix + String(index + 1).padStart(2, '0'))
    for (const pagedSubject of pagedSubjects) await receiveLocalMail(rebuilt.address, pagedSubject)
    const pagedSync = await context.request.post(
      new URL('/api/v1/native-mailboxes/' + rebuilt.id + '/sync', base).href,
      { headers: { Authorization: 'Bearer ' + token } }
    )
    assert.ok(pagedSync.ok(), 'Pagination mailbox synchronization failed: ' + pagedSync.status())
    const readAggregationPage = async pageNumber => {
      const response = await context.request.get(
        new URL('/api/v1/mailbox/agent-inbox?page=' + pageNumber + '&pageSize=20', base).href,
        { headers: { Authorization: 'Bearer ' + token } }
      )
      assert.ok(response.ok(), 'Aggregation page ' + pageNumber + ' failed: ' + response.status())
      return (await response.json()).data
    }
    const firstAggregationPage = await readAggregationPage(1)
    const secondAggregationPage = await readAggregationPage(2)
    assert.ok(firstAggregationPage.total >= pagedSubjects.length, 'Aggregation total must include the 21 new messages')
    assert.equal(firstAggregationPage.records.length, 20)
    assert.equal(secondAggregationPage.page, 2)
    assert.ok(secondAggregationPage.records.length >= 1)
    const firstPageIds = new Set(firstAggregationPage.records.map(item => item.itemId))
    assert.equal(secondAggregationPage.records.some(item => firstPageIds.has(item.itemId)), false,
      'Aggregation pages must not overlap')
    const pagedWindow = new Set(
      [...firstAggregationPage.records, ...secondAggregationPage.records].map(item => item.subject)
    )
    for (const pagedSubject of pagedSubjects) {
      assert.ok(pagedWindow.has(pagedSubject), 'Missing paged subject: ' + pagedSubject)
    }

    await page.locator('.agent-sidebar .all-row').click()
    await page.locator('.agent-sidebar .all-row.active').waitFor()
    const pagedList = page.getByRole('region', { name: 'Agent 邮件列表' })
    await pagedList.locator('.mail-row').first().waitFor()
    const pagination = pagedList.locator('.pagination')
    await pagination.waitFor()
    assert.match((await pagination.textContent()).trim(), /^1–20 \/ \d+$/)
    const uiFirstPage = (await pagedList.locator('.mail-row .subject').allTextContents()).map(text => text.trim())
    assert.equal(new Set(uiFirstPage).size, uiFirstPage.length, 'First UI page must not repeat rows')
    await pagedList.getByRole('button', { name: '下一页' }).click()
    await page.waitForFunction(() => {
      const text = document.querySelector('.agent-list .pagination')?.textContent?.trim() || ''
      return text.startsWith('21–')
    })
    const uiSecondPage = (await pagedList.locator('.mail-row .subject').allTextContents()).map(text => text.trim())
    assert.ok(uiSecondPage.length >= 1)
    assert.equal(uiSecondPage.some(subject => uiFirstPage.includes(subject)), false,
      'UI pages must not overlap')
    const uiWindow = new Set([...uiFirstPage, ...uiSecondPage])
    for (const pagedSubject of pagedSubjects) {
      assert.ok(uiWindow.has(pagedSubject), 'UI pagination is missing: ' + pagedSubject)
    }
    await pagedList.getByRole('button', { name: '上一页' }).click()
    await page.waitForFunction(() => {
      const text = document.querySelector('.agent-list .pagination')?.textContent?.trim() || ''
      return text.startsWith('1–20')
    })
    console.log('Agent Mail pagination: 21 messages span two pages without overlap in API and UI')
  }

  await row.getByRole('button', { name: '发 Key', exact: true }).click()
  await settings.getByRole('heading', { name: '签发新 Key' }).waitFor()
  assert.equal(await settings.getByLabel('选择要管理 Key 的邮箱').inputValue(), String(rebuilt.accountId))

  // 绑定内置 Bot 的只读 Key：真实读取一封原生邮件，再核对邮件头归因与撤销。
  const checkBoundBotAttribution = async () => {
    const requireBinding = process.env.SMAIL_ACCEPTANCE_REQUIRE_BOT_BINDING === '1'
    const missingMessage = 'Key bot binding fields are not in this build; bound-bot attribution check skipped ' +
      '(set SMAIL_ACCEPTANCE_REQUIRE_BOT_BINDING=1 to require it)'
    const botSelect = settings.getByLabel('绑定内置 Bot', { exact: true })
    if (await botSelect.count() === 0) {
      if (requireBinding) assert.fail(missingMessage)
      console.log('Key bot binding: ' + missingMessage)
      return
    }

    const boundKeyName = 'Bound bot ' + prefix
    await settings.getByLabel('选择要管理 Key 的邮箱').selectOption(String(rebuilt.accountId))
    await settings.getByPlaceholder('例如 review-agent').fill(boundKeyName)
    const readToggle = settings.getByRole('checkbox', { name: '允许读取邮箱' })
    if (!(await readToggle.isChecked())) await readToggle.check()
    await settings.getByRole('radio', { name: '禁止发信' }).check()
    await botSelect.selectOption('builtin-assistant')
    const boundIssueResponse = settings.waitForResponse(response =>
      response.request().method() === 'POST' && /\/agent-keys$/.test(response.url()))
    await settings.getByRole('button', { name: '签发 Key', exact: true }).click()
    const issueResponse = await boundIssueResponse
    assert.ok(issueResponse.ok(), 'Issue bound key failed: ' + issueResponse.status())
    const boundIssue = (await issueResponse.json()).data
    const boundKey = boundIssue.key
    assert.ok(boundKey?.startsWith('smk_'), 'Issued bound key is missing')
    const boundPanel = settings.getByRole('status').filter({ hasText: '新 Key 已创建' })
    await boundPanel.waitFor()

    if (!boundIssue.agentKey?.bot?.botId) {
      await boundPanel.getByRole('button', { name: '关闭', exact: true }).click()
      await context.request.delete(
        new URL('/api/v1/mailboxes/ACCOUNT/' + rebuilt.accountId + '/agent-keys/' + boundIssue.agentKey.keyId, base).href,
        { headers: { Authorization: 'Bearer ' + token } }
      )
      if (requireBinding) assert.fail(missingMessage)
      console.log('Key bot binding: response is missing the declared bot; ' + missingMessage)
      return
    }
    assert.equal(boundIssue.agentKey.bot.botId, 'builtin-assistant')
    assert.equal(boundIssue.agentKey.bot.name, 'SMail 助手')
    await boundPanel.getByRole('button', { name: '关闭', exact: true }).click()
    const boundKeyRow = settings.locator('.key-row:not(.revoked)', { hasText: boundKeyName })
    await boundKeyRow.waitFor()
    await boundKeyRow.getByText('SMail 助手', { exact: true }).waitFor()

    const inboxResponse = await context.request.get(
      new URL('/api/v1/mailbox?folder=INBOX&accountId=' + rebuilt.accountId + '&page=1&pageSize=100', base).href,
      { headers: { Authorization: 'Bearer ' + token } }
    )
    assert.ok(inboxResponse.ok(), 'Bound key inbox query failed: ' + inboxResponse.status())
    const localItem = (await inboxResponse.json()).data.records.find(item => item.subject === localSubject)
    assert.ok(localItem, 'The real received native mail was not found: ' + localSubject)
    const boundRead = await context.request.get(
      new URL('/api/v1/agent-api/mailboxes/ACCOUNT/' + rebuilt.accountId + '/messages/' + localItem.itemId, base).href,
      { headers: { 'X-SMail-Key': boundKey } }
    )
    assert.equal(boundRead.status(), 200, 'Bound read-only key detail read failed: ' + boundRead.status())

    const expectedMasked = boundKey.slice(0, 8) + '...'
    const attributionResponse = await context.request.get(
      new URL('/api/v1/mailbox/items/' + localItem.itemId + '/key-attribution', base).href,
      { headers: { Authorization: 'Bearer ' + token } }
    )
    assert.ok(attributionResponse.ok(), 'Key attribution query failed: ' + attributionResponse.status())
    const attribution = (await attributionResponse.json()).data
    const boundEntry = attribution.entries.find(entry =>
      entry.operation === 'READ_DETAIL' && entry.bot?.botId === 'builtin-assistant')
    assert.ok(boundEntry, 'READ_DETAIL/ALLOW attribution with the declared bot is missing')
    assert.equal(boundEntry.bot.name, 'SMail 助手')
    assert.equal(boundEntry.maskedKey, expectedMasked)

    await rail.getByRole('link', { name: 'Agent Mail' }).click()
    const boundAccount = page.locator('.agent-sidebar .account-group', { hasText: rebuilt.address })
    await boundAccount.getByRole('button', { name: /收件箱/ }).click()
    const boundList = page.getByRole('region', { name: 'Agent 邮件列表' })
    await boundList.locator('.mail-row').first().waitFor()
    let boundRow = boundList.locator('.mail-row', { hasText: localSubject })
    if (await boundRow.count() === 0) {
      await boundList.getByRole('button', { name: '下一页' }).click()
      await page.waitForFunction(() => {
        const text = document.querySelector('.agent-list .pagination')?.textContent?.trim() || ''
        return text.startsWith('21–')
      })
      boundRow = boundList.locator('.mail-row', { hasText: localSubject })
    }
    await boundRow.waitFor()
    await boundRow.click()
    await page.getByRole('heading', { name: localSubject, exact: true }).waitFor()
    const usage = page.locator('.agent-thread .thread-key-usage')
    await usage.waitFor()
    const botChip = usage.locator('.key-usage-chip.is-bot', { hasText: 'SMail 助手' })
    await botChip.waitFor()
    const chipText = ((await botChip.textContent()) || '').replace(/\s+/g, ' ').trim()
    const chipTitle = (await botChip.getAttribute('title')) || ''
    assert.match(chipText, /SMail 助手/)
    assert.match(chipText, /读取邮件详情/)
    assert.match(chipTitle, /SMail 助手/)
    assert.match(chipTitle, /读取邮件详情/)
    assert.ok(chipText.includes(expectedMasked), 'Masked key missing from mail header: ' + chipText)
    assert.equal(chipText.includes(boundKey), false, 'Mail header must not leak the full key')
    await snap(page, 'agent-mail-bound-bot')

    await boundKeyRow.getByRole('button', { name: '撤销', exact: true }).click()
    await boundKeyRow.getByRole('button', { name: '确认撤销', exact: true }).click()
    await boundKeyRow.waitFor({ state: 'detached' })
    const revokedBoundKey = await context.request.get(new URL('/api/v1/agent-api/key', base).href, {
      headers: { 'X-SMail-Key': boundKey }
    })
    assert.equal(revokedBoundKey.status(), 401, 'Revoked bound key must be rejected')
    console.log('Key bot binding: bound read-only key produced READ_DETAIL/ALLOW; header shows SMail 助手, masked key, and real read label; key revoked')
  }
  await checkBoundBotAttribution()

  const keyName = 'Acceptance ' + prefix
  await settings.getByPlaceholder('例如 review-agent').fill(keyName)
  await settings.getByRole('radio', { name: '逐封审批' }).check()
  await settings.getByRole('button', { name: '签发 Key', exact: true }).click()
  const newKey = settings.getByRole('status').filter({ hasText: '新 Key 已创建' })
  const key = await newKey.locator('code.plain-key').textContent()
  assert.ok(key?.startsWith('smk_'))
  await newKey.getByRole('button', { name: '关闭', exact: true }).click()
  const submit = async intention => {
    const approvalSubject = 'Workspace ' + intention + ' ' + prefix
    const response = await context.request.post(new URL('/api/v1/agent/mail/send', base).href, {
      headers: { 'X-SMail-Key': key },
      data: {
        to: [peer.address], subject: approvalSubject, contentText: 'Loopback approval verification',
        clientRequestId: intention + '-' + prefix
      }
    })
    assert.equal(response.status(), 202, 'Expected an approval request')
    return approvalSubject
  }
  const rejectedSubject = await submit('reject')
  const approvedSubject = await submit('approve')
  await page.reload()
  const railBadge = page.locator('nav[aria-label="工作台导航"] .count-badge')
  await railBadge.waitFor()
  assert.match(await railBadge.getAttribute('aria-label'), /^\d+ 项待审批$/)
  if (runtimeVisual) {
    await denyVisualViolations(page, 'nav[aria-label="工作台导航"]', [], 'rail badge')
  }
  console.log('Visual: rail pending-approval count badge appeared and uses a neutral background ' +
    (runtimeVisual ? '(runtime and source audit)' : '(source audit; runtime check skipped)'))
  await rail.getByRole('link', { name: '发信审批', exact: true }).click()
  const approvalsPage = page.getByRole('region', { name: '发信审批' })
  const rejectedCard = approvalsPage.locator('.approval-card', { hasText: rejectedSubject })
  await rejectedCard.waitFor()
  await notificationsBell.click()
  await notificationsDrawer.waitFor()
  await notificationsDrawer.locator('.category-chip', { hasText: '待审批发信' }).click()
  const rejectedRow = notificationsDrawer.locator('.drawer-row', { hasText: rejectedSubject })
  await rejectedRow.waitFor()
  await rejectedRow.click()
  const rejectDetail = notificationsDrawer.locator('.row-detail')
  const rejectResponse = page.waitForResponse(response =>
    response.request().method() === 'POST' && /\/agent\/approvals\/[^/]+\/reject$/.test(response.url()))
  await rejectDetail.getByRole('button', { name: '驳回', exact: true }).click()
  assert.ok((await rejectResponse).ok(), 'Rejecting the approval from the drawer failed')
  await rejectDetail.getByText('已拒绝', { exact: true }).first().waitFor()
  await rejectedCard.waitFor({ state: 'detached' })

  const approvedRow = notificationsDrawer.locator('.drawer-row', { hasText: approvedSubject })
  await approvedRow.waitFor()
  await page.keyboard.press('Escape')
  await notificationsDrawer.waitFor({ state: 'detached' })
  const approvedCard = approvalsPage.locator('.approval-card', { hasText: approvedSubject })
  await approvedCard.getByRole('button', { name: '查看详情', exact: true }).click()
  await approvedCard.getByText('Loopback approval verification', { exact: true }).waitFor()
  const approveResponse = page.waitForResponse(response =>
    response.request().method() === 'POST' && /\/agent\/approvals\/[^/]+\/approve$/.test(response.url()))
  await approvedCard.getByRole('button', { name: '批准并发送', exact: true }).click()
  assert.ok((await approveResponse).ok(), 'Approving the request from the approvals page failed')
  await approvedCard.waitFor({ state: 'detached' })
  await notificationsBell.click()
  await approvedRow.locator('.row-summary').filter({ hasText: /^已发送 ·/ }).waitFor()
  await snap(page, 'notification-drawer-approved')
  let delivered = false
  for (let attempt = 0; attempt < 12 && !delivered; attempt += 1) {
    await setTimeout(500)
    const headers = { Authorization: 'Bearer ' + token }
    const sync = await context.request.post(new URL('/api/v1/native-mailboxes/' + peer.id + '/sync', base).href, { headers })
    assert.ok(sync.ok(), 'Recipient synchronization failed')
    const inbox = await context.request.get(new URL('/api/v1/mailbox?folder=INBOX&accountId=' + peer.accountId, base).href, { headers })
    assert.ok(inbox.ok(), 'Recipient inbox query failed')
    delivered = (await inbox.json()).data.records.some(item => item.subject === approvedSubject)
  }
  assert.ok(delivered, 'SMTP relay did not deliver the approved message to the local recipient')
  const keyRow = settings.locator('.key-row:not(.revoked)', { hasText: keyName })
  await keyRow.getByRole('button', { name: '撤销', exact: true }).click()
  await keyRow.getByRole('button', { name: '确认撤销', exact: true }).click()
  await keyRow.waitFor({ state: 'detached' })
  const noLongerValid = await context.request.get(new URL('/api/v1/agent/key/validate', base).href, {
    headers: { 'X-SMail-Key': key }
  })
  assert.equal(noLongerValid.status(), 401)
  const denyKeyResponse = await context.request.post(new URL('/api/v1/mailboxes/ACCOUNT/' + rebuilt.accountId + '/agent-keys', base).href, {
    headers: { Authorization: 'Bearer ' + token },
    data: { name: 'Deny ' + prefix, readAllowed: false, sendPolicy: 'FORBIDDEN' }
  })
  assert.ok(denyKeyResponse.ok(), 'Issue read-forbidden key: ' + denyKeyResponse.status())
  const denyKey = (await denyKeyResponse.json()).data
  const deniedRead = await context.request.get(
    new URL('/api/v1/agent-api/mailboxes/ACCOUNT/' + rebuilt.accountId + '/messages?folder=INBOX&page=1', base).href,
    { headers: { 'X-SMail-Key': denyKey.key } }
  )
  assert.equal(deniedRead.status(), 403, 'A key without read permission must get a real DENY, got ' + deniedRead.status())
  assert.match(await deniedRead.text(), /READ_FORBIDDEN|forbidden|权限/i)
  const revokeDenyKey = await context.request.delete(
    new URL('/api/v1/mailboxes/ACCOUNT/' + rebuilt.accountId + '/agent-keys/' + denyKey.agentKey.keyId, base).href,
    { headers: { Authorization: 'Bearer ' + token } }
  )
  assert.ok(revokeDenyKey.ok(), 'Revoke read-forbidden key: ' + revokeDenyKey.status())
  console.log('Mail Key: real READ_FORBIDDEN DENY returned 403 and the key was revoked')

  // 通知事件 API 未合入时明确跳过；合入后验证安全与访问及 Key 过期占位。
  const notificationProbe = await context.request.get(
    new URL('/api/v1/notifications/events?category=security-access&offset=0&limit=1', base).href,
    { headers: { Authorization: 'Bearer ' + token } }
  )
  const notificationEventsAvailable = notificationProbe.ok()
  if (!notificationEventsAvailable) {
    assert.equal(notificationProbe.status(), 404,
      'Notification event API probe failed: ' + notificationProbe.status())
    console.log('Notifications: event API is not in this build; security-access and Key expiry checks skipped')
  } else {
    const denyKeyId = String(denyKey.agentKey.keyId)
    const denyKeyShort = denyKeyId.length <= 8 ? denyKeyId : denyKeyId.slice(-4)
    const readSecurityEvents = async () => {
      const response = await context.request.get(
        new URL('/api/v1/notifications/events?category=security-access&offset=0&limit=100', base).href,
        { headers: { Authorization: 'Bearer ' + token } }
      )
      assert.ok(response.ok(), 'Security-access events query failed: ' + response.status())
      return (await response.json()).data
    }
    let securityEvent = (await readSecurityEvents()).records.find(event =>
      event.action === 'READ_LIST' && event.keyId === denyKeyId)
    for (let attempt = 0; attempt < 10 && !securityEvent; attempt += 1) {
      await setTimeout(300)
      securityEvent = (await readSecurityEvents()).records.find(event =>
        event.action === 'READ_LIST' && event.keyId === denyKeyId)
    }
    assert.ok(securityEvent, 'The READ_FORBIDDEN denial must appear as this user\'s security-access event')
    assert.equal(securityEvent.category, 'security-access')
    assert.equal(securityEvent.state, 'UNREAD')

    const openNotificationsDrawer = async () => {
      if (await notificationsDrawer.count() === 0) await notificationsBell.click()
      await notificationsDrawer.waitFor()
    }
    const closeNotificationsDrawer = async () => {
      if (await notificationsDrawer.count() === 0) return
      await page.keyboard.press('Escape')
      await notificationsDrawer.waitFor({ state: 'detached' })
    }
    const categoryChip = name => notificationsDrawer.locator('.category-chip', { hasText: name })

    await page.reload()
    await openNotificationsDrawer()
    assert.equal(await notificationsDrawer.getByRole('navigation', { name: '通知分类' }).count(), 0)
    assert.equal(await notificationsDrawer.getByRole('region', { name: /列表$/ }).count(), 0)
    await categoryChip('安全与访问').click()
    const securityRow = notificationsDrawer.locator('.drawer-row', {
      hasText: new RegExp('Key …' + denyKeyShort + '\\s*·\\s*读取列表')
    })
    await securityRow.waitFor()
    assert.match((await securityRow.textContent()) || '', /读取列表/)

    // 抽屉展开未读事件会自动标记为已读：先挂 PATCH waiter，再点击行。
    const autoReadPatch = page.waitForResponse(response =>
      response.request().method() === 'PATCH' && /\/notifications\/events\//.test(response.url()))
    await securityRow.click()
    const autoReadPatchResponse = await autoReadPatch
    assert.ok(autoReadPatchResponse.ok(), 'Auto mark-read on expand failed: ' + autoReadPatchResponse.status())
    assert.equal((await autoReadPatchResponse.json()).data.state, 'READ')
    const securityDetail = notificationsDrawer.locator('.row-detail')
    await securityDetail.getByRole('heading', { name: 'Key 访问被拒绝' }).waitFor()
    const securityState = securityDetail.getByRole('region', { name: '通知状态' })
    await securityState.getByText('已读', { exact: true }).waitFor()
    assert.equal(await securityDetail.getByRole('button', { name: '标为已读', exact: true }).count(), 0,
      'Expanding an unread event must retire the manual mark-read action')

    const handledPatch = page.waitForResponse(response =>
      response.request().method() === 'PATCH' && /\/notifications\/events\//.test(response.url()))
    await securityDetail.getByRole('button', { name: '标为已处理', exact: true }).click()
    const handledPatchResponse = await handledPatch
    assert.ok(handledPatchResponse.ok(), 'Mark security event handled failed: ' + handledPatchResponse.status())
    assert.equal((await handledPatchResponse.json()).data.state, 'HANDLED')
    await securityState.getByText('已处理', { exact: true }).waitFor()
    assert.equal(await securityDetail.getByRole('button', { name: /标为/ }).count(), 0)
    await snap(page, 'notifications-security-access')

    await page.reload()
    await openNotificationsDrawer()
    await categoryChip('安全与访问').click()
    await securityRow.waitFor()
    await securityRow.click()
    await securityDetail.getByRole('heading', { name: 'Key 访问被拒绝' }).waitFor()
    await securityState.getByText('已处理', { exact: true }).waitFor()
    assert.equal(await securityState.getByText('未读', { exact: true }).count(), 0)
    assert.equal(await securityDetail.getByRole('button', { name: /标为/ }).count(), 0)
    console.log('Notifications: security-access entry, automatic read, handled state, and reload persistence passed')

    await categoryChip('Key 即将过期').click()
    const expiryEmpty = notificationsDrawer.locator('.drawer-empty')
    await expiryEmpty.getByText('数据源尚未接入', { exact: true }).waitFor()
    assert.equal(await notificationsDrawer.locator('.drawer-row').count(), 0)
    await snap(page, 'notifications-key-expiry')
    console.log('Notifications: Key-expiry category keeps the explicit unavailable placeholder inside the drawer')

    await closeNotificationsDrawer()
    await rail.getByRole('link', { name: 'Core' }).click()
    await page.locator('.mail-list .mail-row').first().waitFor()
    await page.getByRole('button', { name: 'API Key', exact: true }).click()
    const accessDialog = page.getByRole('dialog', { name: 'API Key', exact: true })
    await accessDialog.waitFor()
    assert.equal(await accessDialog.getByRole('button', { name: /批准|驳回/ }).count(), 0,
      'The API Key dialog must not offer approve or reject actions')
    await page.keyboard.press('Escape')
    await accessDialog.waitFor({ state: 'hidden' })

    await page.goto(new URL('/mail/notifications', base).href)
    await notificationsDrawer.waitFor()
    await page.waitForFunction(() => !location.pathname.endsWith('/mail/notifications'))
    const restoredPath = new URL(page.url()).pathname
    assert.match(restoredPath, /^\/mail\/(?:core|agent-mail|bots)(?:\/|$)/,
      'The notifications deep link must fall back to the last workspace, got ' + restoredPath)
    await closeNotificationsDrawer()
    assert.ok(new URL(page.url()).pathname.startsWith(restoredPath),
      'Closing the drawer must keep the restored workspace path')
    console.log('Notifications: /mail/notifications opens the drawer over the last workspace and closes in place')
  }

  if (process.env.SMAIL_ACCEPTANCE_CONNECTION_FAILURE === '1') {
    const failedConnection = await context.request.post(new URL('/api/v1/mail-accounts/test', base).href, {
      headers: { Authorization: 'Bearer ' + token },
      data: {
        provider: 'CUSTOM', email: 'failure@example.test', secret: 'not-a-real-secret',
        imapHost: '127.0.0.1', imapPort: 1, imapSecurity: 'NONE',
        smtpHost: '127.0.0.1', smtpPort: 1, smtpSecurity: 'NONE'
      }
    })
    const failedBody = await failedConnection.json()
    assert.equal(failedBody.code, 0, JSON.stringify(failedBody))
    assert.equal(failedBody.data.ok, false)
    assert.equal(failedBody.data.imapOk, false)
    assert.equal(failedBody.data.smtpOk, false)
    assert.ok(failedBody.data.imapMessage)
    if (notificationEventsAvailable) {
      const failureEvents = await context.request.get(
        new URL('/api/v1/notifications/events?category=connection-failure&offset=0&limit=100', base).href,
        { headers: { Authorization: 'Bearer ' + token } }
      )
      assert.ok(failureEvents.ok(), 'Connection-failure events query failed: ' + failureEvents.status())
      const failureRecords = (await failureEvents.json()).data.records
      assert.equal(failureRecords.some(event => event.accountEmail === 'failure@example.test'), false,
        'A connection test failure must not be recorded as a sync_error notification')
    }
    console.log('Connection test probe: IMAP/SMTP test failed as expected; not treated as a sync_error notification')
  }
  console.log('Notifications and Mail Key: issue, reject, approve for loopback delivery, and revoke passed')
  assert.deepEqual(errors, [])
} finally {
  await browser.close()
}
