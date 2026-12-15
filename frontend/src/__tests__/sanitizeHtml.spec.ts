import { describe, expect, it } from 'vitest'
import { sanitizeHtml } from '../utils/sanitizeHtml'

describe('sanitizeHtml', () => {
  it('strips script tags, event handlers, and javascript URLs while keeping safe formatting', () => {
    const dirty = `
      <p onclick="alert(1)">Hello <strong>SmartMail</strong></p>
      <script>alert('xss')</script>
      <iframe src="https://evil.test"></iframe>
      <a href="javascript:alert(1)">Bad Link</a>
      <a href="https://smartmail.local/docs">Safe Link</a>
    `
    const clean = sanitizeHtml(dirty)

    expect(clean).toContain('<strong>SmartMail</strong>')
    expect(clean).not.toContain('<script')
    expect(clean).not.toContain('<iframe')
    expect(clean).not.toContain('onclick')
    expect(clean).not.toContain('javascript:')
    expect(clean).toContain('href="https://smartmail.local/docs"')
    expect(clean).toContain('rel="noopener noreferrer"')
  })
})
