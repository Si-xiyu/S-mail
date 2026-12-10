import type { SendApprovalStatus } from '../../types/mail'

import type { NotificationEvent } from '../../api/notifications'

export type NotificationCategoryId =
  | 'pending'
  | 'keys-expiring'
  | 'connection-failure'
  | 'automation-failure'
  | 'security-access'
  | 'all'

export type NotificationSource = 'approvals' | 'events' | 'unavailable'

export interface NotificationCategoryMeta {
  id: NotificationCategoryId
  label: string
  description: string
  source: NotificationSource
}

export const NOTIFICATION_CATEGORIES: NotificationCategoryMeta[] = [
  {
    id: 'all',
    label: '全部',
    description: '当前已接入数据源中的全部通知。',
    source: 'approvals'
  },
  {
    id: 'pending',
    label: '待审批发信',
    description: 'Agent 通过 Key 请求发送、等待你决定的邮件。',
    source: 'approvals'
  },
  {
    id: 'keys-expiring',
    label: 'Key 即将过期',
    description: '即将到期或需要续期的 API Key。',
    source: 'unavailable'
  },
  {
    id: 'connection-failure',
    label: '连接或 API 失败',
    description: '邮箱连接、同步或邮件服务调用失败。',
    source: 'events'
  },
  {
    id: 'automation-failure',
    label: '自动运行失败',
    description: 'Bot 自动运行失败的单次记录。',
    source: 'unavailable'
  },
  {
    id: 'security-access',
    label: '安全与访问',
    description: '已归属当前用户的 Key 访问被拒绝的记录。',
    source: 'events'
  },
  {
    id: 'all',
    label: '全部',
    description: '当前已接入数据源中的全部通知。',
    source: 'approvals'
  }
]

export const DEFAULT_NOTIFICATION_CATEGORY: NotificationCategoryId = 'pending'

export const categoryById = (id: NotificationCategoryId): NotificationCategoryMeta =>
  NOTIFICATION_CATEGORIES.find(category => category.id === id) ?? NOTIFICATION_CATEGORIES[0]

export const isDataCategory = (id: NotificationCategoryId): boolean =>
  categoryById(id).source !== 'unavailable'

export const eventStateLabels = { UNREAD: '未读', READ: '已读', HANDLED: '已处理' }

const eventActionLabels: Record<string, string> = {
  AUTHENTICATE: '认证失败',
  READ_LIST: '读取列表',
  READ_SEARCH: '搜索邮件',
  READ_DETAIL: '读取邮件详情',
  READ_ATTACHMENT: '读取附件',
  KEY_SELF: '查询 Key 信息',
  KEY_VERIFY: '验证 Key',
  KEY_ISSUE: '签发 Key',
  KEY_LIST: '查询 Key 列表',
  KEY_REVOKE: '撤销 Key',
  KEY_REVOKE_ALL: '批量撤销 Key'
}

export const eventTitle = (event: NotificationEvent): string =>
  event.category === 'connection-failure' ? '邮箱同步失败' : 'Key 访问被拒绝'

export const eventSummary = (event: NotificationEvent): string =>
  event.category === 'connection-failure'
    ? event.accountEmail || '邮箱'
    : `Key ${shortKeyId(event.keyId)} · ${eventActionLabels[event.action || ''] || '其他操作'}`

export const approvalStatusForCategory = (
  id: NotificationCategoryId
): SendApprovalStatus | 'ALL' | null => {
  if (id === 'pending') return 'PENDING'
  if (id === 'all') return 'ALL'
  return null
}

export const APPROVAL_STATUS_LABELS: Record<SendApprovalStatus, string> = {
  PENDING: '待审批',
  APPROVED: '已批准',
  SUBMITTING: '正在提交',
  SUBMITTED: '已发送',
  FAILED: '发送失败',
  UNKNOWN: '结果未知',
  REJECTED: '已拒绝',
  CANCELLED: '已取消'
}

export const approvalStatusLabel = (status: SendApprovalStatus): string =>
  APPROVAL_STATUS_LABELS[status] || status

export type StatusTone = 'pending' | 'success' | 'danger' | 'info'

export const approvalStatusTone = (status: SendApprovalStatus): StatusTone => {
  if (status === 'PENDING') return 'pending'
  if (status === 'APPROVED' || status === 'SUBMITTED') return 'success'
  if (status === 'FAILED' || status === 'REJECTED' || status === 'CANCELLED') return 'danger'
  return 'info'
}

export const formatDateTime = (value?: string | null): string => {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString()
}

/**
 * 抽屉条目用相对时间，超过一周回落到完整时间。
 * now 可注入，便于测试不受运行时钟影响。
 */
export const formatRelativeTime = (
  value: string | null | undefined,
  now: number = Date.now()
): string => {
  if (!value) return '—'
  const time = new Date(value).getTime()
  if (Number.isNaN(time)) return value
  const diff = now - time
  if (diff < 0) return formatDateTime(value)
  if (diff < 60_000) return '刚刚'
  const minutes = Math.floor(diff / 60_000)
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  const days = Math.floor(hours / 24)
  if (days === 1) return '昨天'
  if (days < 7) return `${days} 天前`
  return formatDateTime(value)
}

/** Key 属于凭证标识，列表中只展示可辨认的短 ID。 */
export const shortKeyId = (value?: string | null): string => {
  if (!value) return '—'
  if (value.length <= 8) return `…${value}`
  return `…${value.slice(-4)}`
}
