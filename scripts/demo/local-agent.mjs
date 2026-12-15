#!/usr/bin/env node
/**
 * A local external Agent that is woken by SMail Core webhooks.
 *
 * It verifies X-SMail-Signature, then uses its own Agent Key to call the Core MCP
 * tools. Set SM_AUTO_REPLY=1 to also send an approval-required reply via MCP.
 *
 * Example:
 *   SMK=smk_xxx SM_WEBHOOK_SECRET=whsec_xxx node scripts/demo/local-agent.mjs
 */
import { createHmac, timingSafeEqual } from 'node:crypto'
import { createServer } from 'node:http'

const port = Number(process.env.SM_AGENT_PORT || 8799)
const key = process.env.SMK
const secret = process.env.SM_WEBHOOK_SECRET || ''
const mcpUrl = process.env.SMAIL_MCP_URL || 'http://127.0.0.1:8080/mcp'
const autoReply = process.env.SM_AUTO_REPLY === '1'

if (!key) {
  console.error('SMK is required')
  process.exit(2)
}

let nextId = 1

async function rpc(method, params) {
  const response = await fetch(mcpUrl, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-smail-key': key },
    body: JSON.stringify({ jsonrpc: '2.0', id: nextId++, method, params: params ?? {} })
  })
  const text = await response.text()
  if (!response.ok) {
    throw new Error(`MCP HTTP ${response.status}: ${text}`)
  }
  const body = JSON.parse(text)
  if (body.error) {
    throw new Error(`MCP ${body.error.code}: ${body.error.message}`)
  }
  return body.result
}

async function callTool(name, args) {
  const result = await rpc('tools/call', { name, arguments: args ?? {} })
  const text = result?.content?.find(item => item.type === 'text')?.text
  if (result?.isError) {
    throw new Error(text || `tool ${name} failed`)
  }
  return text ? JSON.parse(text) : null
}

function verify(rawBody, header) {
  if (!secret) {
    return true
  }
  if (!header || !header.startsWith('sha256=')) {
    return false
  }
  const expected = 'sha256=' + createHmac('sha256', secret).update(rawBody).digest('hex')
  const left = Buffer.from(expected)
  const right = Buffer.from(header)
  return left.length === right.length && timingSafeEqual(left, right)
}

async function handle(event) {
  console.log(`[local-agent] event=${event.event} delivery=${event.deliveryId}`)
  if (event.event === 'mail.received') {
    const detail = await callTool('smail_get_message', { itemId: event.message.itemId })
    const message = detail.message
    console.log(`[local-agent] message #${message.itemId} from ${message.senderEmail}: ${message.subject}`)
    console.log(`[local-agent] body: ${(message.contentText || '').replace(/\s+/g, ' ').slice(0, 160)}`)

    if (autoReply) {
      const reply = await callTool('smail_send_email', {
        to: [event.message.sender],
        subject: `Re: ${event.message.subject}`,
        text: '已收到你的邮件，正在处理。',
        clientRequestId: `local-agent-${event.deliveryId}`
      })
      console.log(`[local-agent] reply status=${reply.sendRequest?.status} requestId=${reply.sendRequest?.requestId}`)
    }
    return
  }

  if (event.event === 'schedule.tick') {
    const listed = await callTool('smail_list_messages', { folder: 'INBOX', page: 1, pageSize: 5 })
    console.log(`[local-agent] scheduled inbox total=${listed.page?.total}`)
    return
  }

  const who = await callTool('smail_whoami')
  console.log(`[local-agent] test wake-up mailbox=${who.key?.mailbox?.address} sendPolicy=${who.key?.permissions?.sendPolicy}`)
}

const server = createServer((request, response) => {
  if (request.method === 'GET' && request.url === '/health') {
    response.writeHead(200, { 'content-type': 'application/json' })
    response.end(JSON.stringify({ ok: true, port }))
    return
  }
  if (request.method !== 'POST' || request.url !== '/hook') {
    response.writeHead(404)
    response.end()
    return
  }

  const chunks = []
  request.on('data', chunk => chunks.push(chunk))
  request.on('end', async () => {
    const raw = Buffer.concat(chunks)
    if (!verify(raw, request.headers['x-smail-signature'])) {
      console.warn('[local-agent] invalid signature; rejecting')
      response.writeHead(401)
      response.end()
      return
    }
    try {
      const event = JSON.parse(raw.toString('utf8'))
      await handle(event)
      response.writeHead(204)
      response.end()
    } catch (error) {
      console.error('[local-agent] handler failed:', error.message)
      response.writeHead(500, { 'content-type': 'application/json' })
      response.end(JSON.stringify({ error: error.message }))
    }
  })
})

server.listen(port, '127.0.0.1', () => {
  console.log(`[local-agent] listening on http://127.0.0.1:${port}/hook (autoReply=${autoReply})`)
})
