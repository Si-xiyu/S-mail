import { sanitizeHtml } from '../../utils/sanitizeHtml'

/**
 * 轻量 Markdown 渲染：项目没有引入 Markdown 依赖，这里只覆盖 Agent 回复常见的
 * 段落、换行、列表、行内代码、粗体和链接，并在返回前统一走 sanitizeHtml。
 * 原始内容先做 HTML 转义，所以回复里的 HTML 不会被执行。
 */
const escapeHtml = (value: string): string =>
  value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')

const INLINE_CODE = /`([^`\n]+)`/g
const BOLD = /\*\*([^*\n]+)\*\*/g
const LINK = /\[([^\]\n]+)\]\((https?:\/\/[^\s)]+|mailto:[^\s)]+)\)/g
const BULLET = /^[-*]\s+/
const ORDERED = /^\d+\.\s+/

function renderInline(text: string): string {
  return escapeHtml(text)
    .replace(INLINE_CODE, '<code>$1</code>')
    .replace(BOLD, '<strong>$1</strong>')
    .replace(LINK, '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>')
}

function renderTextBlock(block: string): string {
  const lines = block.split('\n')
  const compact = lines.map(line => line.trim()).filter(Boolean)

  if (compact.length && compact.every(line => BULLET.test(line))) {
    return `<ul>${compact.map(line => `<li>${renderInline(line.replace(BULLET, ''))}</li>`).join('')}</ul>`
  }
  if (compact.length && compact.every(line => ORDERED.test(line))) {
    return `<ol>${compact.map(line => `<li>${renderInline(line.replace(ORDERED, ''))}</li>`).join('')}</ol>`
  }

  const heading = /^(#{1,3})\s+(.*)$/.exec(compact[0] ?? '')
  if (heading && compact.length === 1) {
    const level = heading[1].length + 2
    return `<h${level}>${renderInline(heading[2])}</h${level}>`
  }

  return `<p>${lines.map(renderInline).join('<br>')}</p>`
}

function renderProse(text: string): string {
  return text
    .split(/\n{2,}/)
    .map(block => block.replace(/^\n+|\n+$/g, ''))
    .filter(Boolean)
    .map(renderTextBlock)
    .join('')
}

export function renderChatMarkdown(raw: string | null | undefined): string {
  if (!raw || !raw.trim()) return ''
  const source = raw.replace(/\r\n/g, '\n')
  const fenced = /```([^\n`]*)\n([\s\S]*?)```/g
  const chunks: string[] = []
  let cursor = 0

  for (const match of source.matchAll(fenced)) {
    const index = match.index ?? 0
    const before = source.slice(cursor, index)
    if (before.trim()) chunks.push(renderProse(before))
    chunks.push(`<pre><code>${escapeHtml(match[2].replace(/\n$/, ''))}</code></pre>`)
    cursor = index + match[0].length
  }

  const rest = source.slice(cursor)
  if (rest.trim()) chunks.push(renderProse(rest))

  return sanitizeHtml(chunks.join(''))
}
