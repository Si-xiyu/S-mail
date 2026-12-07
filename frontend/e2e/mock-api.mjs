import http from 'node:http'
import fs from 'node:fs'
import path from 'node:path'

/**
 * 前端浏览器回归用 API 替身。
 *
 * 只实现 A01.4 / A04.3 / A05.2 / A05.3 已约定的接口，用于在后端合入前
 * 验证真实浏览器交互。不要把这里的响应当作后端契约实现。
 */

const PORT = Number(process.env.E2E_MOCK_PORT || 8081)
const artifactDir = process.env.E2E_ARTIFACT_DIR || 'e2e/.artifacts'
fs.mkdirSync(artifactDir, { recursive: true })
const logFile = path.join(artifactDir, 'requests.log')
fs.writeFileSync(logFile, '')

let nextAccountId = 50
let nextKeyId = 100
let nextNativeId = 20

const initialAccounts = [
  { id: 1, provider: 'QQ', email: 'writer@qq.com', connected: true, lastSyncedAt: '2026-12-07T08:00:00', syncError: null },
  { id: 2, provider: 'GMAIL', email: 'owner@gmail.com', connected: true, lastSyncedAt: '2026-12-07T07:00:00', syncError: null },
  { id: 3, provider: 'PROJECT', email: 'project@smail.local', connected: true, lastSyncedAt: '2026-12-07T06:00:00', syncError: null }
]

const initialKeys = [{
  id: 11,
  accountId: 1,
  name: 'review-agent',
  keyPrefix: 'smail_ab12',
  readEnabled: true,
  sendPolicy: 'APPROVAL',
  status: 'ACTIVE',
  createdAt: '2026-12-07T08:00:00',
  lastUsedAt: null,
  revokedAt: null
}]

const initialApprovals = [{
  id: 5,
  status: 'PENDING',
  accountId: 1,
  accountEmail: 'writer@qq.com',
  apiKeyId: 11,
  apiKeyName: 'review-agent',
  to: ['alice@example.com'],
  cc: [],
  bcc: [],
  subject: '季度复盘',
  contentText: '请查收本季度复盘。',
  contentHtml: null,
  attachments: [{ id: 3, fileName: 'report.pdf', mimeType: 'application/pdf', fileSize: 2048 }],
  requestedAt: '2026-12-07T09:00:00',
  decidedAt: null,
  rejectionReason: null,
  executionStatus: null,
  executionError: null,
  resultMailId: null
}]

const initialNativeMailboxes = [{
  id: 12,
  accountId: 34,
  address: 'review@smail.local',
  localPart: 'review',
  displayName: 'Review Agent',
  domain: 'smail.local',
  status: 'ACTIVE',
  generation: 1,
  createdAt: '2026-12-07T08:00:00',
  deletedAt: null
}]

let accounts = structuredClone(initialAccounts)
let keys = structuredClone(initialKeys)
let approvals = structuredClone(initialApprovals)
let nativeMailboxes = structuredClone(initialNativeMailboxes)

const ok = (data) => ({ code: 0, message: 'ok', data })
const fail = (message, code = 400) => ({ code, message, data: null })

const server = http.createServer((req, res) => {
  const url = new URL(req.url, `http://127.0.0.1:${PORT}`)
  let raw = ''
  req.on('data', chunk => { raw += chunk })
  req.on('end', () => {
    fs.appendFileSync(logFile, `${req.method} ${url.pathname}${url.search} ${raw}\n`)
    const send = (status, body) => {
      res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' })
      res.end(JSON.stringify(body))
    }
    const body = raw ? JSON.parse(raw) : {}
    const requestPath = url.pathname

    if (requestPath === '/__reset') {
      accounts = structuredClone(initialAccounts)
      keys = structuredClone(initialKeys)
      approvals = structuredClone(initialApprovals)
      nativeMailboxes = structuredClone(initialNativeMailboxes)
      nextAccountId = 50
      nextKeyId = 100
      nextNativeId = 20
      return send(200, ok({ reset: true }))
    }
    if (requestPath === '/__health') {
      return send(200, ok({ status: 'UP' }))
    }

    if (req.method === 'GET' && requestPath === '/api/v1/users/me') {
      return send(200, ok({
        id: 7,
        email: 'owner@smartmail.local',
        username: 'Owner',
        status: 'ACTIVE',
        settings: { aiEnabled: false, agentAutoWriteEnabled: false, preSendCheckEnabled: false }
      }))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/mailbox') {
      return send(200, ok({ records: [], total: 0, page: 1, pageSize: 20 }))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/workspace/mail-items') {
      return send(200, ok({ records: [], total: 0, page: 1, pageSize: 20 }))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/workspace/views') {
      return send(200, ok({ views: [], folders: [], categories: [] }))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/categories') {
      return send(200, ok([]))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/notifications/poll') {
      return send(200, ok({
        unreadCount: 0, newMailCount: 0, inboxCount: 0, junkCount: 0,
        unreadByLabel: {}, cursor: '2026-12-07T09:00:00'
      }))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/mail-accounts') {
      return send(200, ok(accounts))
    }
    if (req.method === 'POST' && requestPath === '/api/v1/mail-accounts/imap/test') {
      return send(200, ok({
        ok: true,
        imapOk: true,
        imapMessage: 'IMAP 登录成功',
        smtpOk: true,
        smtpMessage: 'SMTP 登录成功',
        resolvedPreset: body.preset || 'CUSTOM',
        imapHost: body.imapHost || 'imap.qq.com',
        imapPort: body.imapPort || 993,
        smtpHost: body.smtpHost || 'smtp.qq.com',
        smtpPort: body.smtpPort || 465,
        discoveredFolders: ['INBOX', 'Sent']
      }))
    }
    if (req.method === 'POST' && requestPath === '/api/v1/mail-accounts') {
      const existing = accounts.find(item => item.provider === body.provider && item.email === body.email)
      if (existing) {
        existing.connected = true
        existing.lastSyncedAt = new Date().toISOString()
        existing.syncError = null
        return send(200, ok({ id: existing.id }))
      }
      const account = {
        id: nextAccountId++,
        provider: body.provider || 'IMAP_SMTP',
        email: body.email,
        displayName: body.displayName || null,
        connected: true,
        lastSyncedAt: new Date().toISOString(),
        syncError: null
      }
      accounts.push(account)
      return send(200, ok({ id: account.id }))
    }
    const syncMatch = requestPath.match(/^\/api\/v1\/mail-accounts\/(\d+)\/sync$/)
    if (req.method === 'POST' && syncMatch) {
      return send(200, ok({ imported: 2, accountId: Number(syncMatch[1]), syncStatus: 'OK' }))
    }
    const keysMatch = requestPath.match(/^\/api\/v1\/mail-accounts\/(\d+)\/api-keys$/)
    if (keysMatch) {
      const accountId = Number(keysMatch[1])
      if (req.method === 'GET') {
        return send(200, ok(keys.filter(item => item.accountId === accountId)))
      }
      if (req.method === 'POST') {
        const key = {
          id: nextKeyId++,
          accountId,
          name: body.name,
          keyPrefix: 'smail_ef56',
          readEnabled: body.readEnabled,
          sendPolicy: body.sendPolicy,
          status: 'ACTIVE',
          createdAt: new Date().toISOString(),
          lastUsedAt: null,
          revokedAt: null
        }
        keys.push(key)
        return send(200, ok({ key, plaintextKey: 'smail_ef56_full_secret_browser' }))
      }
    }
    const revokeMatch = requestPath.match(/^\/api\/v1\/mail-accounts\/(\d+)\/api-keys\/(\d+)$/)
    if (req.method === 'DELETE' && revokeMatch) {
      const target = keys.find(item => item.id === Number(revokeMatch[2]))
      if (target) {
        target.status = 'REVOKED'
        target.revokedAt = new Date().toISOString()
      }
      return send(200, ok(null))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/send-approvals') {
      const status = url.searchParams.get('status')
      const list = !status || status === 'ALL'
        ? approvals
        : approvals.filter(item => item.status === status)
      return send(200, ok(list))
    }
    const approveMatch = requestPath.match(/^\/api\/v1\/send-approvals\/(\d+)\/approve$/)
    if (req.method === 'POST' && approveMatch) {
      const target = approvals.find(item => item.id === Number(approveMatch[1]))
      if (target) {
        target.status = 'SENT'
        target.decidedAt = new Date().toISOString()
        target.executionStatus = 'SUBMITTED'
        target.resultMailId = 900
      }
      return send(200, ok(target))
    }
    const rejectMatch = requestPath.match(/^\/api\/v1\/send-approvals\/(\d+)\/reject$/)
    if (req.method === 'POST' && rejectMatch) {
      const target = approvals.find(item => item.id === Number(rejectMatch[1]))
      if (target) {
        target.status = 'REJECTED'
        target.decidedAt = new Date().toISOString()
        target.rejectionReason = body.reason || null
      }
      return send(200, ok(target))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/native-mailboxes') {
      return send(200, ok(nativeMailboxes))
    }
    if (req.method === 'POST' && requestPath === '/api/v1/native-mailboxes') {
      if (nativeMailboxes.some(item => item.localPart === body.localPart)) {
        return send(409, fail('该地址已被占用', 409))
      }
      const mailbox = {
        id: nextNativeId++,
        accountId: 100 + nextNativeId,
        address: `${body.localPart}@smail.local`,
        localPart: body.localPart,
        displayName: body.displayName || null,
        domain: 'smail.local',
        status: 'ACTIVE',
        generation: 1,
        createdAt: new Date().toISOString(),
        deletedAt: null
      }
      nativeMailboxes.push(mailbox)
      return send(200, ok(mailbox))
    }
    const nativeMatch = requestPath.match(/^\/api\/v1\/native-mailboxes\/(\d+)$/)
    if (req.method === 'DELETE' && nativeMatch) {
      const id = Number(nativeMatch[1])
      const target = nativeMailboxes.find(item => item.id === id)
      if (!target) return send(404, fail('邮箱不存在', 404))
      if (String(body.confirmAddress || '').toLowerCase() !== target.address.toLowerCase()) {
        return send(400, fail('输入的地址与待删除邮箱不一致', 400))
      }
      nativeMailboxes.splice(nativeMailboxes.indexOf(target), 1)
      return send(200, ok({
        id,
        address: target.address,
        status: 'DELETED',
        alreadyDeleted: false,
        deletedAt: new Date().toISOString(),
        revokedKeyCount: 2,
        cancelledApprovalCount: 1,
        purgedMailCount: 7
      }))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/agent/health') {
      return send(200, ok({
        globalEnabled: false, userAiEnabled: false, agentAutoWriteEnabled: false,
        reachable: false, status: 'DISABLED', pluginVersion: 'test', provider: 'none',
        model: 'none', capabilities: {}, llmUsage: {}
      }))
    }

    send(404, fail(`no mock route: ${req.method} ${requestPath}`, 404))
  })
})

server.listen(PORT, '127.0.0.1', () => {
  console.log(`mock api listening on ${PORT}`)
})
