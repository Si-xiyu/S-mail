#!/usr/bin/env node
/**
 * Minimal MCP Streamable HTTP client for SMail Core.
 *
 * Usage:
 *   SMAIL_MCP_URL=http://127.0.0.1:8080/mcp SMK=smk_xxx node scripts/demo/mcp-client.mjs
 *   SMK=smk_xxx node scripts/demo/mcp-client.mjs call smail_get_message '{"itemId":42}'
 */
const url = process.env.SMAIL_MCP_URL || 'http://127.0.0.1:8080/mcp'
const key = process.env.SMK
if (!key) {
  console.error('SMK is required (a mailbox-scoped Agent Key)')
  process.exit(2)
}

let nextId = 1

async function rpc(method, params) {
  const response = await fetch(url, {
    method: 'POST',
    headers: {
      'content-type': 'application/json',
      'x-smail-key': key
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: nextId++, method, params: params ?? {} })
  })
  const text = await response.text()
  let body
  try {
    body = text ? JSON.parse(text) : null
  } catch {
    throw new Error(`HTTP ${response.status}: ${text}`)
  }
  if (!response.ok) {
    throw new Error(`HTTP ${response.status}: ${JSON.stringify(body)}`)
  }
  if (body?.error) {
    throw new Error(`JSON-RPC ${body.error.code}: ${body.error.message}`)
  }
  return body?.result
}

async function callTool(name, args) {
  const result = await rpc('tools/call', { name, arguments: args ?? {} })
  const text = result?.content?.find(item => item.type === 'text')?.text
  if (result?.isError) {
    throw new Error(text || `tool ${name} failed`)
  }
  return text ? JSON.parse(text) : null
}

const [command, tool, rawArgs] = process.argv.slice(2)

if (command === 'call') {
  if (!tool) {
    console.error('usage: mcp-client.mjs call <tool> [json-args]')
    process.exit(2)
  }
  const args = rawArgs ? JSON.parse(rawArgs) : {}
  console.log(JSON.stringify(await callTool(tool, args), null, 2))
  process.exit(0)
}

const init = await rpc('initialize', {
  protocolVersion: '2025-06-18',
  capabilities: {},
  clientInfo: { name: 'smail-demo-client', version: '1.0.0' }
})
console.log('initialize:', JSON.stringify(init))

const tools = await rpc('tools/list', {})
console.log('tools:', tools.tools.map(item => item.name).join(', '))

console.log('whoami:', JSON.stringify(await callTool('smail_whoami')))

const listed = await callTool('smail_list_messages', { folder: 'INBOX', page: 1, pageSize: 5 })
console.log('inbox page:', JSON.stringify({
  total: listed.page?.total,
  records: listed.page?.records?.map(item => ({
    itemId: item.itemId,
    subject: item.subject,
    sender: item.senderEmail,
    receivedAt: item.receivedAt
  }))
}, null, 2))

if (listed.page?.records?.length) {
  const first = listed.page.records[0]
  const detail = await callTool('smail_get_message', { itemId: first.itemId })
  console.log('first message detail:', JSON.stringify({
    itemId: detail.message?.itemId,
    subject: detail.message?.subject,
    sender: detail.message?.senderEmail,
    text: detail.message?.contentText?.slice(0, 120),
    attachments: detail.message?.attachments?.length ?? 0
  }, null, 2))
}
