import assert from 'node:assert/strict'
import { mkdir } from 'node:fs/promises'
import { createConnection } from 'node:net'
import { createInterface } from 'node:readline'
import { setTimeout } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright-core'

const base = new URL(process.env.SMAIL_ACCEPTANCE_URL || 'http://127.0.0.1:5187')
assert.match(base.origin, /^http:\/\/(?:localhost|127\.0\.0\.1):\d+$/, 'Use an isolated local Core and Server')
const artifacts = new URL('./.artifacts/workspace-acceptance/', import.meta.url)
await mkdir(artifacts, { recursive: true })
const snap = (page, name) => page.screenshot({ path: fileURLToPath(new URL(name + '.png', artifacts)) })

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
  assert.deepEqual((await demoAccount.locator('.folder-row:not(.other) .folder-label').allTextContents()).sort(),
    ['收件箱', '草稿', '已发送', '已删除', '垃圾邮件', '存档'].sort())
  assert.equal(await page.getByText('合并收件箱', { exact: true }).count(), 0)
  assert.equal(await page.getByRole('button', { name: '全局助手', exact: true }).count(), 0)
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
  await page.getByRole('region', { name: '还没有 Agent 邮箱' }).waitFor()
  await snap(page, 'agent-mail-empty')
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

  await row.getByRole('button', { name: '发 Key', exact: true }).click()
  await settings.getByRole('heading', { name: '签发新 Key' }).waitFor()
  assert.equal(await settings.getByLabel('选择要管理 Key 的邮箱').inputValue(), String(rebuilt.accountId))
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
  await rail.getByRole('link', { name: '通知', exact: true }).click()
  await page.getByText(rejectedSubject, { exact: true }).first().click()
  await page.getByRole('button', { name: '驳回', exact: true }).click()
  await page.getByText('已拒绝', { exact: true }).first().waitFor()
  await page.getByText(approvedSubject, { exact: true }).first().click()
  await page.getByRole('button', { name: '批准并发送', exact: true }).click()
  await page.getByText('已发送', { exact: true }).first().waitFor()
  await snap(page, 'notification-approved')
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
  console.log('Notifications and Mail Key: issue, reject, approve for loopback delivery, and revoke passed')
  assert.deepEqual(errors, [])
} finally {
  await browser.close()
}
