import axios, { type AxiosRequestConfig } from 'axios'

export type NotificationEventCategory = 'connection-failure' | 'security-access'
export type NotificationEventState = 'UNREAD' | 'READ' | 'HANDLED'
export type NotificationEventUpdate = Exclude<NotificationEventState, 'UNREAD'>

export interface NotificationEvent {
  id: string
  category: NotificationEventCategory
  accountEmail: string | null
  keyId: string | null
  action: string | null
  occurredAt: string
  state: NotificationEventState
}

interface EventPage {
  records: NotificationEvent[]
  total: number
}

const http = axios.create({ baseURL: '/api/v1/notifications/events', timeout: 15000 })

async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const token = localStorage.getItem('smartmail_token')
  try {
    const { data } = await http.request<{ code: number; data: T; message: string }>({
      ...config,
      headers: token ? { Authorization: `Bearer ${token}` } : undefined
    })
    if (data.code !== 0) throw new Error(data.message)
    return data.data
  } catch (error) {
    if (axios.isAxiosError(error)) {
      if (error.response?.status === 401 && localStorage.getItem('smartmail_token') === token) {
        localStorage.removeItem('smartmail_token')
        localStorage.removeItem('smartmail_user')
        window.dispatchEvent(new CustomEvent('smartmail:unauthorized'))
      }
      throw new Error(error.response?.data?.message || '无法连接通知服务')
    }
    throw error
  }
}

export function listNotificationEvents(category: NotificationEventCategory | 'all', offset: number, limit: number) {
  return request<EventPage>({ method: 'GET', params: { category, offset, limit } })
}

export function markNotificationEvent(id: string, state: NotificationEventUpdate) {
  return request<NotificationEvent>({ method: 'PATCH', url: `/${encodeURIComponent(id)}`, data: { state } })
}
