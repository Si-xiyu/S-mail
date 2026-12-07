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
  { id: 3, provider: 'PROJECT', email: 'project@smail.local', connected: true, lastSyncedAt: '2026-12-07T06:00:00', syncError: null },
  { id: 34, provider: 'NATIVE', email: 'review@smail.local', connected: true, lastSyncedAt: '2026-12-07T05:00:00', syncError: null }
]

const initialKeys = [{
  keyId: 11,
  keyPrefix: 'smk_ab12',
  name: 'review-agent',
  mailbox: { type: 'ACCOUNT', id: 1, address: 'writer@qq.com', provider: 'QQ' },
  permissions: { read: true, sendPolicy: 'APPROVAL_REQUIRED', canSendDirectly: false, requiresApproval: true },
  status: 'ACTIVE',
  createdAt: '2026-12-07T08:00:00',
  lastUsedAt: null,
  revokedAt: null,
  revokedReason: null
}]

const initialApprovals = [{
  requestId: 'req-5',
  mailboxId: 1,
  mailboxEmail: 'writer@qq.com',
  keyId: '11',
  subject: '季度复盘',
  recipients: { to: ['alice@example.com'], cc: [], bcc: [] },
  status: 'PENDING',
  attachmentCount: 1,
  attempts: 0,
  createdAt: '2026-12-07T09:00:00',
  updatedAt: '2026-12-07T09:00:00',
  submittedAt: null,
  detail: {
    mailboxKind: 'ACCOUNT',
    sendPolicy: 'APPROVAL_REQUIRED',
    contentText: '请查收本季度复盘。',
    contentHtml: null,
    attachments: [{ id: 3, name: 'report.pdf', mimeType: 'application/pdf', fileSize: 2048, sha256: 'x', downloadUrl: '/api/v1/agent/approvals/req-5/attachments/3' }],
    result: null,
    errorMessage: null,
    rejectReason: null,
    cancelReason: null,
    approvedAt: null,
    rejectedAt: null,
    cancelledAt: null,
    submittingAt: null,
    completedAt: null
  }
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
    if (req.method === 'POST' && requestPath === '/api/v1/mail-accounts/test') {
      return send(200, ok({
        ok: true,
        imapOk: true,
        imapMessage: 'IMAP 登录成功',
        smtpOk: true,
        smtpMessage: 'SMTP 登录成功',
        preset: body.preset || 'CUSTOM',
        imapHost: body.imapHost || 'imap.qq.com',
        imapPort: body.imapPort || 993,
        imapSecurity: body.imapSecurity || 'SSL',
        smtpHost: body.smtpHost || 'smtp.qq.com',
        smtpPort: body.smtpPort || 465,
        smtpSecurity: body.smtpSecurity || 'SSL',
        folders: [
          { remoteName: 'INBOX', localFolder: 'INBOX', messageCount: 2, unreadCount: 1 },
          { remoteName: 'Sent', localFolder: 'SENT', messageCount: 1, unreadCount: 0 }
        ]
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
        provider: body.provider || 'CUSTOM',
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
    const keysMatch = requestPath.match(/^\/api\/v1\/mailboxes\/ACCOUNT\/(\d+)\/agent-keys$/)
    if (keysMatch) {
      const accountId = Number(keysMatch[1])
      if (req.method === 'GET') {
        return send(200, ok(keys.filter(item => item.mailbox.id === accountId)))
      }
      if (req.method === 'POST') {
        const policy = body.sendPolicy || 'FORBIDDEN'
        const key = {
          keyId: nextKeyId++,
          keyPrefix: 'smk_ef56',
          name: body.name,
          mailbox: { type: 'ACCOUNT', id: accountId, address: accounts.find(item => item.id === accountId)?.email || 'writer@qq.com', provider: 'QQ' },
          permissions: {
            read: body.readAllowed !== false,
            sendPolicy: policy,
            canSendDirectly: policy === 'ALLOWED',
            requiresApproval: policy === 'APPROVAL_REQUIRED'
          },
          status: 'ACTIVE',
          createdAt: new Date().toISOString(),
          lastUsedAt: null,
          revokedAt: null,
          revokedReason: null
        }
        keys.push(key)
        return send(200, ok({ key: 'smk_ef56_full_secret_browser', agentKey: key }))
      }
    }
    const revokeMatch = requestPath.match(/^\/api\/v1\/mailboxes\/ACCOUNT\/(\d+)\/agent-keys\/(\d+)$/)
    if (req.method === 'DELETE' && revokeMatch) {
      const target = keys.find(item => item.keyId === Number(revokeMatch[2]))
      if (target) {
        target.status = 'REVOKED'
        target.revokedAt = new Date().toISOString()
      }
      return send(200, ok(null))
    }
    if (req.method === 'GET' && requestPath === '/api/v1/agent/approvals') {
      const status = url.searchParams.get('status')
      const mailboxId = url.searchParams.get('mailboxId')
      const page = Number(url.searchParams.get('page') || 1)
      const pageSize = Number(url.searchParams.get('pageSize') || 20)
      const filtered = approvals.filter(item =>
        (!status || item.status === status)
        && (!mailboxId || item.mailboxId === Number(mailboxId)))
      const start = (page - 1) * pageSize
      return send(200, ok({
        records: filtered.slice(start, start + pageSize),
        total: filtered.length,
        page,
        pageSize
      }))
    }
    const approvalDetailMatch = requestPath.match(/^\/api\/v1\/agent\/approvals\/(req-[^/]+)$/)
    if (req.method === 'GET' && approvalDetailMatch) {
      const target = approvals.find(item => item.requestId === approvalDetailMatch[1])
      if (!target) return send(404, fail('审批不存在', 404))
      return send(200, ok({ ...target, ...target.detail }))
    }
    const approveMatch = requestPath.match(/^\/api\/v1\/agent\/approvals\/(req-[^/]+)\/approve$/)
    if (req.method === 'POST' && approveMatch) {
      const target = approvals.find(item => item.requestId === approveMatch[1])
      if (target) {
        target.status = 'SUBMITTED'
        target.submittedAt = new Date().toISOString()
        target.detail.result = { status: 'SUBMITTED', mailId: 900, messageNo: 'mock-900', submitted: ['alice@example.com'], error: null }
      }
      return send(200, ok({ ...target, ...target.detail }))
    }
    const retryMatch = requestPath.match(/^\/api\/v1\/agent\/approvals\/(req-[^/]+)\/retry$/)
    if (req.method === 'POST' && retryMatch) {
      const target = approvals.find(item => item.requestId === retryMatch[1])
      if (target) {
        target.status = 'SUBMITTING'
        target.detail.submittingAt = new Date().toISOString()
      }
      return send(200, ok({ ...target, ...target.detail }))
    }
    const attachmentMatch = requestPath.match(/^\/api\/v1\/agent\/approvals\/(req-[^/]+)\/attachments\/(\d+)$/)
    if (req.method === 'GET' && attachmentMatch) {
      res.writeHead(200, { 'Content-Type': 'application/pdf' })
      return res.end(Buffer.from('%PDF-1.4 mock'))
    }
    const rejectMatch = requestPath.match(/^\/api\/v1\/agent\/approvals\/(req-[^/]+)\/reject$/)
    if (req.method === 'POST' && rejectMatch) {
      const target = approvals.find(item => item.requestId === rejectMatch[1])
      if (target) {
        target.status = 'REJECTED'
        target.detail.rejectedAt = new Date().toISOString()
        target.detail.rejectReason = body.reason || null
      }
      return send(200, ok({ ...target, ...target.detail }))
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
