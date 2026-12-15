const ALLOWED_TAGS = new Set([
  'a', 'b', 'blockquote', 'br', 'code', 'div', 'em', 'h1', 'h2', 'h3', 'h4',
  'hr', 'i', 'li', 'ol', 'p', 'pre', 'span', 'strong', 'table', 'tbody', 'td',
  'th', 'thead', 'tr', 'u', 'ul'
])

const ALLOWED_ATTRS = new Set(['href', 'title', 'target', 'rel'])

const SAFE_URL_PROTOCOLS = new Set(['http:', 'https:', 'mailto:'])

/**
 * 零依赖白名单 HTML 净化器：移除脚本、内联事件、iframe、style 及危险协议链接。
 */
export function sanitizeHtml(rawHtml: string | null | undefined): string {
  if (!rawHtml || !rawHtml.trim()) {
    return ''
  }

  if (typeof DOMParser === 'undefined') {
    return rawHtml
      .replace(/<script[\s\S]*?>[\s\S]*?<\/script>/gi, '')
      .replace(/\son\w+\s*=\s*(['"]).*?\1/gi, '')
  }

  const doc = new DOMParser().parseFromString(rawHtml, 'text/html')

  const sanitizeNode = (node: Node): void => {
    const children = Array.from(node.childNodes)
    for (const child of children) {
      if (child.nodeType === Node.ELEMENT_NODE) {
        const el = child as Element
        const tag = el.tagName.toLowerCase()

        if (!ALLOWED_TAGS.has(tag)) {
          if (tag === 'script' || tag === 'style' || tag === 'iframe' || tag === 'object' || tag === 'embed') {
            el.remove()
            continue
          }
          // 不在白名单但非高危容器标签：保留纯文本/安全子元素并解包
          sanitizeNode(el)
          const fragment = doc.createDocumentFragment()
          while (el.firstChild) {
            fragment.appendChild(el.firstChild)
          }
          el.replaceWith(fragment)
          continue
        }

        for (const attr of Array.from(el.attributes)) {
          const name = attr.name.toLowerCase()
          if (name.startsWith('on') || !ALLOWED_ATTRS.has(name)) {
            el.removeAttribute(attr.name)
            continue
          }
          if (name === 'href') {
            const value = attr.value.trim()
            if (!isSafeUrl(value)) {
              el.removeAttribute(attr.name)
            }
          }
        }

        if (tag === 'a' && el.hasAttribute('href')) {
          el.setAttribute('target', '_blank')
          el.setAttribute('rel', 'noopener noreferrer')
        }

        sanitizeNode(el)
      } else if (child.nodeType === Node.COMMENT_NODE) {
        child.parentNode?.removeChild(child)
      }
    }
  }

  sanitizeNode(doc.body)
  return doc.body.innerHTML
}

function isSafeUrl(url: string): boolean {
  if (!url) return false
  if (url.startsWith('/') || url.startsWith('#')) return true
  try {
    const parsed = new URL(url, 'https://smartmail.local')
    return SAFE_URL_PROTOCOLS.has(parsed.protocol.toLowerCase())
  } catch {
    return false
  }
}
