export function formatRelativeTimeZh(iso: string, nowMs: number = Date.now()): string {
  const date = new Date(iso)
  const timestamp = date.getTime()
  if (Number.isNaN(timestamp)) return ''

  const diff = Math.max(0, nowMs - timestamp)
  const minutes = Math.floor(diff / 60000)
  const hours = Math.floor(diff / 3600000)
  const days = Math.floor(diff / 86400000)

  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  if (hours < 24) return `${hours} 小时前`
  if (days === 1) return '昨天'
  if (days < 7) return `${days} 天前`

  const now = new Date(nowMs)
  if (date.getFullYear() === now.getFullYear()) {
    return `${date.getMonth() + 1}月${date.getDate()}日`
  }
  return `${date.getFullYear()}/${date.getMonth() + 1}/${date.getDate()}`
}

const AVATAR_PALETTES = [
  { bg: 'rgba(79, 70, 229, 0.14)', fg: '#4f46e5' },
  { bg: 'rgba(14, 165, 233, 0.14)', fg: '#0284c7' },
  { bg: 'rgba(16, 185, 129, 0.14)', fg: '#059669' },
  { bg: 'rgba(245, 158, 11, 0.15)', fg: '#d97706' },
  { bg: 'rgba(236, 72, 153, 0.14)', fg: '#db2777' },
  { bg: 'rgba(139, 92, 246, 0.14)', fg: '#7c3aed' },
  { bg: 'rgba(20, 184, 166, 0.14)', fg: '#0d9488' },
  { bg: 'rgba(249, 115, 22, 0.14)', fg: '#ea580c' }
]

export function senderAvatarStyle(email: string): { letter: string; bg: string; fg: string } {
  const clean = (email || '?').trim()
  const letter = (clean.charAt(0) || '?').toUpperCase()
  let hash = 0
  for (let i = 0; i < clean.length; i++) {
    hash = (hash * 31 + clean.charCodeAt(i)) >>> 0
  }
  const palette = AVATAR_PALETTES[hash % AVATAR_PALETTES.length]
  return { letter, ...palette }
}
