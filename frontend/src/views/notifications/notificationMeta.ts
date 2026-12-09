import type { SendApprovalStatus } from '../../types/mail'

/**
 * 通知空间的分类与审批展示元数据。
 *
 * 目前只有发信审批有真实数据源；其余分类保持显式占位，
 * 在对应接口接入前不生成任何示例条目。
 */
export type NotificationCategoryId =
  | 'pending'
  | 'keys-expiring'
  | 'connection-failure'
  | 'automation-failure'
  | 'security-access'
  | 'all'

export type NotificationSource = 'approvals' | 'unavailable'

export interface NotificationCategoryMeta {
  id: NotificationCategoryId
  label: string
  description: string
  source: NotificationSource
}

export const NOTIFICATION_CATEGORIES: NotificationCategoryMeta[] = [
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
    source: 'unavailable'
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
    description: '外部 Key 的可疑访问行为，例如异常频率读取或陌生 Key 发信。',
    source: 'unavailable'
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
  categoryById(id).source === 'approvals'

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

/** Key 属于凭证标识，列表中只展示可辨认的短 ID。 */
export const shortKeyId = (value?: string | null): string => {
  if (!value) return '—'
  if (value.length <= 8) return `…${value}`
  return `…${value.slice(-4)}`
}
