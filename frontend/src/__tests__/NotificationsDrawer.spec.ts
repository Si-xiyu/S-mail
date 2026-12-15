import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent } from 'vue'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import { listNotificationEvents, markNotificationEvent, type NotificationEvent } from '../api/notifications'
import AppRail from '../components/AppRail.vue'
import NotificationsDrawer from '../components/NotificationsDrawer.vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useNotificationCenterStore } from '../stores/notificationCenter'
import type { SendApproval } from '../types/mail'

const { messageSuccess, messageError } = vi.hoisted(() => ({
  messageSuccess: vi.fn(),
  messageError: vi.fn()
}))

vi.mock('element-plus', () => ({
  ElMessage: { success: messageSuccess, error: messageError, warning: vi.fn(), info: vi.fn() }
}))

vi.mock('../api/client', () => ({
  listSendApprovals: vi.fn(),
  getSendApproval: vi.fn(),
  approveSendApproval: vi.fn(),
  rejectSendApproval: vi.fn(),
  retrySendApproval: vi.fn(),
  downloadApprovalAttachment: vi.fn()
}))

vi.mock('../api/notifications', () => ({
  listNotificationEvents: vi.fn(),
  markNotificationEvent: vi.fn()
}))

const denial: NotificationEvent = {
  id: 'deny:19',
  category: 'security-access',
  accountEmail: null,
  keyId: '61',
  action: 'READ_LIST',
  occurredAt: '2026-12-09T14:00:00',
  state: 'UNREAD'
}

const syncFailure: NotificationEvent = {
  id: 'sync:1:2026-12-09',
  category: 'connection-failure',
  accountEmail: 'writer@qq.com',
  keyId: null,
  action: null,
  occurredAt: '2026-12-09T15:00:00',
  state: 'UNREAD'
}

const approval = (overrides: Partial<SendApproval> = {}): SendApproval => ({
  id: 'req-1',
  status: 'PENDING',
  accountId: 1,
  accountEmail: 'writer@qq.com',
  apiKeyId: '11',
  to: ['alice@example.com'],
  cc: [],
  bcc: [],
  subject: '季度复盘',
  contentText: '请查收本季度复盘。',
  contentHtml: null,
  attachments: [
    { id: 3, fileName: 'report.pdf', mimeType: 'application/pdf', fileSize: 2048 }
  ],
  attachmentCount: 1,
  requestedAt: '2026-12-07T09:00:00',
  updatedAt: '2026-12-07T09:00:00',
  decidedAt: null,
  rejectionReason: null,
  cancelReason: null,
  attempts: 0,
  executionStatus: null,
  executionError: null,
  resultMailId: null,
  ...overrides
})

const summaryOf = (record: SendApproval): SendApproval => ({
  ...record,
  contentText: undefined,
  attachments: []
})

let allApprovals: SendApproval[] = []

const paged = (
  records: SendApproval[],
  params: { page?: number; pageSize?: number } = {}
) => {
  const page = params.page ?? 1
  const pageSize = params.pageSize ?? 20
  const start = (page - 1) * pageSize
  return {
    records: records.slice(start, start + pageSize).map(summaryOf),
    total: records.length,
    page,
    pageSize
  }
}

const Harness = defineComponent({
  components: { AppRail, NotificationsDrawer },
  setup() {
    const center = useNotificationCenterStore()
    return { center }
  },
  template: `
    <div>
      <AppRail active-space="core" :pending-count="center.pendingCount" />
      <NotificationsDrawer />
    </div>
  `
})

let wrappers: VueWrapper<any>[] = []

const mountHarness = async (): Promise<{ wrapper: VueWrapper<any>; router: Router; store: ReturnType<typeof useNotificationCenterStore> }> => {
  const pinia = createPinia()
  setActivePinia(pinia)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:pathMatch(.*)*', component: { template: '<div />' } }]
  })
  await router.push('/')
  await router.isReady()
  const wrapper = mount(Harness, {
    attachTo: document.body,
    global: { plugins: [pinia, router] }
  })
  wrappers.push(wrapper)
  await settle()
  return { wrapper, router, store: useNotificationCenterStore() }
}

const settle = async (): Promise<void> => {
  for (let index = 0; index < 6; index += 1) await flushPromises()
}

const bellOf = (wrapper: VueWrapper<any>) => wrapper.get('button[aria-label="通知"]')

const openDrawer = async (wrapper: VueWrapper<any>) => {
  await bellOf(wrapper).trigger('click')
  await settle()
}

const categoryChip = (wrapper: VueWrapper<any>, label: string) => {
  const chip = wrapper.findAll('.category-chip').find(item => item.text().includes(label))
  if (!chip) throw new Error(`没有找到分类：${label}`)
  return chip
}

const byButtonText = (wrapper: VueWrapper<any>, text: string) => {
  const button = wrapper.findAll('button').find(item => item.text().trim() === text)
  if (!button) throw new Error(`没有找到按钮：${text}`)
  return button
}

const rowElements = (wrapper: VueWrapper<any>) => wrapper.findAll('.drawer-item')

const setScrollToBottom = (wrapper: VueWrapper<any>) => {
  const body = wrapper.get('.drawer-body').element as HTMLElement
  Object.defineProperty(body, 'scrollHeight', { value: 1000, configurable: true })
  Object.defineProperty(body, 'clientHeight', { value: 400, configurable: true })
  body.scrollTop = 620
  return body
}

beforeEach(() => {
  vi.clearAllMocks()
  allApprovals = []
  vi.mocked(listNotificationEvents).mockResolvedValue({ records: [], total: 0 })
  vi.mocked(apiClient.listSendApprovals).mockImplementation(async (params = {}) => {
    const records = params.status === 'PENDING'
      ? allApprovals.filter(item => item.status === 'PENDING')
      : allApprovals
    return paged(records, params)
  })
  vi.mocked(apiClient.getSendApproval).mockImplementation(async (id: string) => {
    const found = allApprovals.find(item => item.id === id)
    if (!found) throw new Error('审批不存在')
    return found
  })
  vi.mocked(apiClient.downloadApprovalAttachment).mockResolvedValue(undefined)
})

afterEach(() => {
  for (const wrapper of wrappers) wrapper.unmount()
  wrappers = []
  document.body.innerHTML = ''
  vi.useRealTimers()
})

describe('NotificationsDrawer', () => {
  it('opens from the bell, focuses the drawer and returns focus on close', async () => {
    allApprovals = [approval()]
    const { wrapper, store } = await mountHarness()
    const bell = bellOf(wrapper)

    expect(bell.attributes('aria-expanded')).toBe('false')
    await openDrawer(wrapper)

    const drawer = wrapper.get('.notifications-drawer')
    expect(drawer.attributes('role')).toBe('dialog')
    expect(drawer.attributes('aria-modal')).toBe('true')
    expect(drawer.attributes('aria-labelledby')).toBe('notifications-title')
    expect(bell.attributes('aria-expanded')).toBe('true')
    expect(bell.classes()).toContain('active')
    expect(document.activeElement).toBe(wrapper.get('#notifications-title').element)

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await settle()

    expect(store.isOpen).toBe(false)
    expect(wrapper.find('.notifications-drawer').exists()).toBe(false)
    expect(bell.attributes('aria-expanded')).toBe('false')
    expect(document.activeElement).toBe(bell.element)
  })

  it('closes on the backdrop and on a second bell click but not on clicks inside', async () => {
    allApprovals = [approval()]
    const { wrapper, store } = await mountHarness()
    await openDrawer(wrapper)

    await wrapper.get('.drawer-head').trigger('click')
    expect(store.isOpen).toBe(true)

    await wrapper.get('.notifications-overlay').trigger('click')
    await settle()
    expect(store.isOpen).toBe(false)

    await openDrawer(wrapper)
    expect(store.isOpen).toBe(true)
    await bellOf(wrapper).trigger('click')
    await settle()
    expect(store.isOpen).toBe(false)
  })

  it('switches category, reloads the list and collapses the expanded row', async () => {
    allApprovals = [approval()]
    vi.mocked(listNotificationEvents).mockResolvedValue({ records: [denial], total: 1 })
    const { wrapper, store } = await mountHarness()
    await openDrawer(wrapper)

    expect(rowElements(wrapper)).toHaveLength(1)
    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()
    expect(wrapper.find('.row-detail').exists()).toBe(true)
    expect(store.expandedId).toBe('req-1')

    await categoryChip(wrapper, '全部').trigger('click')
    await settle()

    expect(listNotificationEvents).toHaveBeenCalledWith('all', 0, 19)
    expect(rowElements(wrapper)).toHaveLength(2)
    expect(wrapper.findAll('.row-title').map(row => row.text()))
      .toEqual(['季度复盘', 'Key 访问被拒绝'])
    expect(wrapper.find('.row-detail').exists()).toBe(false)
    expect(store.expandedId).toBeNull()
    expect((wrapper.get('.drawer-body').element as HTMLElement).scrollTop).toBe(0)
  })

  it('appends the next page on scroll without duplicates and stops at the end', async () => {
    allApprovals = Array.from({ length: 25 }, (_, index) => approval({
      id: `req-${index + 1}`,
      subject: `待审批 ${index + 1}`
    }))
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)

    expect(rowElements(wrapper)).toHaveLength(20)
    const body = setScrollToBottom(wrapper)
    await wrapper.get('.drawer-body').trigger('scroll')
    await settle()

    expect(apiClient.listSendApprovals).toHaveBeenLastCalledWith(
      expect.objectContaining({ status: 'PENDING', page: 2, pageSize: 20 })
    )
    expect(rowElements(wrapper)).toHaveLength(25)
    const ids = rowElements(wrapper).map(row => row.attributes('data-notification-id'))
    expect(new Set(ids).size).toBe(25)

    const callsAfterFirstPage = vi.mocked(apiClient.listSendApprovals).mock.calls.length
    body.scrollTop = 1000
    await wrapper.get('.drawer-body').trigger('scroll')
    await settle()
    expect(vi.mocked(apiClient.listSendApprovals).mock.calls.length).toBe(callsAfterFirstPage)
  })

  it('shows the empty state when a category has no records', async () => {
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)

    expect(wrapper.get('.drawer-empty h3').text()).toBe('没有待审批的发信请求')
    expect(rowElements(wrapper)).toHaveLength(0)
  })

  it('renders a retryable error and recovers', async () => {
    allApprovals = [approval()]
    vi.mocked(apiClient.listSendApprovals).mockImplementation(async (params = {}) => {
      if ((params.pageSize ?? 20) === 20) throw new Error('后端暂时不可用')
      return { records: [], total: 1, page: 1, pageSize: 1 }
    })
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)

    expect(wrapper.find('.drawer-state.error-state').text()).toContain('后端暂时不可用')
    expect(rowElements(wrapper)).toHaveLength(0)

    vi.mocked(apiClient.listSendApprovals).mockImplementation(async (params = {}) =>
      paged(allApprovals, params))
    await wrapper.get('.drawer-state.error-state .retry-btn').trigger('click')
    await settle()

    expect(wrapper.find('.drawer-state.error-state').exists()).toBe(false)
    expect(rowElements(wrapper)).toHaveLength(1)
  })

  it('expands an event in place, marks it read automatically and then handled', async () => {
    vi.mocked(listNotificationEvents).mockImplementation(async category => ({
      records: category === 'connection-failure' ? [syncFailure] : [denial],
      total: 1
    }))
    vi.mocked(markNotificationEvent)
      .mockResolvedValueOnce({ ...denial, state: 'READ' })
      .mockResolvedValueOnce({ ...denial, state: 'HANDLED' })
    const { wrapper, store } = await mountHarness()
    await openDrawer(wrapper)
    await categoryChip(wrapper, '安全与访问').trigger('click')
    await settle()

    expect(wrapper.find('.unread-dot').exists()).toBe(true)
    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()

    expect(wrapper.find('.row-detail').exists()).toBe(true)
    expect(markNotificationEvent).toHaveBeenCalledWith('deny:19', 'READ')
    expect(wrapper.get('.row-detail').text()).toContain('Key 访问被拒绝')
    expect(wrapper.find('.unread-dot').exists()).toBe(false)

    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()
    expect(wrapper.find('.row-detail').exists()).toBe(false)

    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()
    expect(markNotificationEvent).toHaveBeenCalledTimes(1)

    await byButtonText(wrapper, '标为已处理').trigger('click')
    await settle()
    expect(markNotificationEvent).toHaveBeenCalledWith('deny:19', 'HANDLED')
    expect(store.updatingEventId).toBeNull()
  })

  it('approves in place and updates the badge, row summary and expanded detail', async () => {
    allApprovals = [approval()]
    const { wrapper, store } = await mountHarness()
    await openDrawer(wrapper)
    expect(store.pendingCount).toBe(1)

    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()
    vi.mocked(apiClient.approveSendApproval).mockResolvedValue(approval({
      status: 'SUBMITTED',
      decidedAt: '2026-12-07T10:00:00',
      executionStatus: 'SUBMITTED',
      resultMailId: 900
    }))

    await wrapper.get('.action-card .primary-btn').trigger('click')
    await settle()

    expect(apiClient.approveSendApproval).toHaveBeenCalledWith('req-1')
    expect(store.pendingCount).toBe(0)
    expect(wrapper.get('.drawer-item .row-summary').text()).toContain('已发送')
    expect(wrapper.get('.row-detail .detail-head .status-chip').text()).toBe('已发送')
    expect(wrapper.get('.row-detail .action-line.success-text').text()).toBe('已批准并发送。')
    expect(wrapper.find('.chip-count').exists()).toBe(false)
    expect(messageSuccess).toHaveBeenCalledWith('已批准并发送。')
  })

  it('rejects with an optional reason and keeps the result visible', async () => {
    allApprovals = [approval()]
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)
    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()
    vi.mocked(apiClient.rejectSendApproval).mockResolvedValue(approval({
      status: 'REJECTED',
      decidedAt: '2026-12-07T10:00:00',
      rejectionReason: '内容不合适'
    }))

    await wrapper.get('.reject-input').setValue('内容不合适')
    await wrapper.get('.action-card .danger-btn').trigger('click')
    await settle()

    expect(apiClient.rejectSendApproval).toHaveBeenCalledWith('req-1', { reason: '内容不合适' })
    expect(wrapper.get('.row-detail .detail-head .status-chip').text()).toBe('已拒绝')
    expect(wrapper.get('.row-detail .reason-line').text()).toContain('内容不合适')
    expect(wrapper.get('.drawer-item .row-summary').text()).toContain('已拒绝')
  })

  it('opens, switches category, loads the target page and expands the focused notification', async () => {
    allApprovals = Array.from({ length: 25 }, (_, index) => approval({
      id: `req-${index + 1}`,
      subject: `待审批 ${index + 1}`
    }))
    const { wrapper, store } = await mountHarness()

    store.open({ focusId: 'req-21' })
    await settle()

    expect(store.isOpen).toBe(true)
    expect(store.activeCategoryId).toBe('all')
    expect(categoryChip(wrapper, '全部').classes()).toContain('active')
    expect(apiClient.listSendApprovals).toHaveBeenCalledWith(
      expect.objectContaining({ status: 'ALL', page: 2 })
    )
    expect(store.expandedId).toBe('req-21')
    expect(wrapper.get('.drawer-item.highlighted').attributes('data-notification-id')).toBe('req-21')
    expect(wrapper.get('.row-detail').text()).toContain('待审批 21')
    expect(apiClient.getSendApproval).toHaveBeenCalledWith('req-21')
  })

  it('opens on an event id from another page and marks it read', async () => {
    vi.mocked(listNotificationEvents).mockResolvedValue({ records: [denial], total: 1 })
    vi.mocked(markNotificationEvent).mockResolvedValue({ ...denial, state: 'READ' })
    const { wrapper, store } = await mountHarness()

    store.open({ focusId: 'deny:19' })
    await settle()

    expect(store.isOpen).toBe(true)
    expect(store.expandedId).toBe('deny:19')
    expect(wrapper.find('.drawer-item.highlighted').exists()).toBe(true)
    expect(markNotificationEvent).toHaveBeenCalledWith('deny:19', 'READ')
  })

  it('keeps the event expanded when automatic read marking fails', async () => {
    vi.mocked(listNotificationEvents).mockResolvedValue({ records: [denial], total: 1 })
    vi.mocked(markNotificationEvent).mockRejectedValue(new Error('网络错误'))
    const { wrapper, store } = await mountHarness()
    await openDrawer(wrapper)
    await categoryChip(wrapper, '安全与访问').trigger('click')
    await settle()

    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()

    expect(store.expandedId).toBe('deny:19')
    expect(wrapper.find('.row-detail').exists()).toBe(true)
    expect(wrapper.get('.row-detail .error-text').text()).toContain('网络错误')
    expect(store.updatingEventId).toBeNull()
  })

  it('reuses the loaded list when reopened instead of loading a new page', async () => {
    allApprovals = [approval()]
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)
    const callsBefore = vi.mocked(apiClient.listSendApprovals).mock.calls.length

    await bellOf(wrapper).trigger('click')
    await settle()
    await bellOf(wrapper).trigger('click')
    await settle()

    expect(rowElements(wrapper)).toHaveLength(1)
    const reloadedPages = vi.mocked(apiClient.listSendApprovals).mock.calls
      .slice(callsBefore)
      .filter(([params]) => (params?.pageSize ?? 20) === 20)
    expect(reloadedPages).toHaveLength(0)
  })

  it('retries a failed approval from the expanded row', async () => {
    allApprovals = [approval({
      id: 'req-9',
      status: 'FAILED',
      subject: '发送失败的复盘',
      executionStatus: 'FAILED',
      executionError: 'SMTP 550'
    })]
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)
    expect(rowElements(wrapper)).toHaveLength(0)
    await categoryChip(wrapper, '全部').trigger('click')
    await settle()

    expect(rowElements(wrapper)).toHaveLength(1)
    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()
    vi.mocked(apiClient.retrySendApproval).mockResolvedValue(approval({
      id: 'req-9',
      status: 'SUBMITTED',
      subject: '发送失败的复盘'
    }))

    await wrapper.get('.action-card .primary-btn').trigger('click')
    await settle()

    expect(apiClient.retrySendApproval).toHaveBeenCalledWith('req-9')
    expect(wrapper.get('.row-detail .detail-head .status-chip').text()).toBe('已发送')
    expect(wrapper.get('.row-detail .action-line.success-text').text()).toBe('已重新提交并发送。')
  })

  it('downloads an expanded approval attachment', async () => {
    allApprovals = [approval()]
    const { wrapper } = await mountHarness()
    await openDrawer(wrapper)
    await rowElements(wrapper)[0].get('.drawer-row').trigger('click')
    await settle()

    await wrapper.get('.attachment-link').trigger('click')
    await settle()

    expect(apiClient.downloadApprovalAttachment).toHaveBeenCalledWith('req-1', 3, 'report.pdf')
  })

  it('caps the rail badge at 99+', async () => {
    const { wrapper } = await mountHarness()
    useMailboxAdminStore().setPendingApprovalCount(120)
    await settle()

    expect(wrapper.get('.count-badge').text()).toBe('99+')
  })
})
