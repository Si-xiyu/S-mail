import type { BotSessionFilter } from '../../types/mail'

export const SESSION_FILTERS: Array<{ value: BotSessionFilter; label: string }> = [
  { value: 'all', label: '全部' },
  { value: 'chat', label: '对话' },
  { value: 'run', label: '自动运行' }
]

export const sessionKindLabel = (kind: string): string => (kind === 'run' ? '自动运行' : '对话')

const MINUTE = 60_000
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

/** 会话列表时间：刚刚 / N 分钟前 / N 小时前 / 昨天 / M月D日 / Y/M/D。 */
export function formatRelativeTime(value: string | null | undefined, now: number = Date.now()): string {
  if (!value) return ''
  const timestamp = Date.parse(value)
  if (Number.isNaN(timestamp)) return ''
  const diff = now - timestamp

  if (diff < MINUTE) return '刚刚'
  if (diff < HOUR) return `${Math.floor(diff / MINUTE)} 分钟前`
  if (diff < DAY) return `${Math.floor(diff / HOUR)} 小时前`
  if (diff < 2 * DAY) return '昨天'

  const date = new Date(timestamp)
  const today = new Date(now)
  if (date.getFullYear() === today.getFullYear()) {
    return `${date.getMonth() + 1}月${date.getDate()}日`
  }
  return `${date.getFullYear()}/${date.getMonth() + 1}/${date.getDate()}`
}

export function formatFullTime(value: string | null | undefined): string {
  if (!value) return ''
  const timestamp = Date.parse(value)
  if (Number.isNaN(timestamp)) return ''
  return new Date(timestamp).toLocaleString('zh-CN', { hour12: false })
}
