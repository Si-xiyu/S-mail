import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import { listNotificationEvents, markNotificationEvent, type NotificationEvent } from '../api/notifications'
import NotificationsPage from '../pages/NotificationsPage.vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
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

const mountPage = async () => {
  const pinia = createPinia()
  setActivePinia(pinia)
  const wrapper = mount(NotificationsPage, { global: { plugins: [pinia] } })
  await flushPromises()
  await flushPromises()
  await flushPromises()
  return wrapper
}

const categoryButton = (wrapper: VueWrapper<any>, label: string) => {
  const button = wrapper.findAll('.category-item').find(item => item.text().includes(label))
  if (!button) throw new Error(`没有找到分类：${label}`)
  return button
}

const byButtonText = (wrapper: VueWrapper<any>, text: string) => {
  const button = wrapper.findAll('button').find(item => item.text().trim() === text)
  if (!button) throw new Error(`没有找到按钮：${text}`)
  return button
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

describe('NotificationsPage', () => {
  it('renders every category and loads real pending approvals with detail', async () => {
    const pending = approval()
    const sent = approval({
      id: 'req-2',
      status: 'SUBMITTED',
      subject: '已发送测试',
      requestedAt: '2026-12-06T09:00:00'
    })
    allApprovals = [pending, sent]

    const wrapper = await mountPage()

    expect(wrapper.findAll('.category-label').map(node => node.text())).toEqual([
      '待审批发信',
      'Key 即将过期',
      '连接或 API 失败',
      '自动运行失败',
      '安全与访问',
      '全部'
    ])
    expect(wrapper.find('.count-badge').text()).toBe('1')
    expect(wrapper.findAll('.notification-row')).toHaveLength(1)
    expect(wrapper.find('.notification-row .row-subject').text()).toBe('季度复盘')
    expect(wrapper.find('.notification-row .status-chip').text()).toBe('待审批')

    expect(apiClient.listSendApprovals).toHaveBeenCalledWith(
      expect.objectContaining({ status: 'PENDING', page: 1, pageSize: 20 })
    )
    expect(apiClient.getSendApproval).toHaveBeenCalledWith('req-1')
    expect(wrapper.find('.detail-head h2').text()).toBe('季度复盘')
    expect(wrapper.find('.mail-body').text()).toContain('请查收本季度复盘。')
    expect(wrapper.findAll('.attachment-link')).toHaveLength(1)
  })

  it('keeps approve and reject actions only in the detail pane', async () => {
    allApprovals = [approval()]
    const wrapper = await mountPage()

    expect(wrapper.find('.notification-row').findAll('button')).toHaveLength(0)
    expect(wrapper.find('.notification-row').text()).not.toContain('批准')
    expect(wrapper.findAll('.reject-input')).toHaveLength(1)
    expect(wrapper.find('.action-card .primary-btn').text()).toBe('批准并发送')
    expect(wrapper.find('.action-card .danger-btn').text()).toBe('驳回')
  })

  it('approves from the detail pane and removes the decided request from the pending list', async () => {
    allApprovals = [approval()]
    const wrapper = await mountPage()
    expect(useMailboxAdminStore().pendingApprovalCount).toBe(1)
    vi.mocked(apiClient.approveSendApproval).mockResolvedValue(approval({
      status: 'SUBMITTED',
      decidedAt: '2026-12-07T10:00:00',
      executionStatus: 'SUBMITTED',
      resultMailId: 900
    }))

    await wrapper.find('.action-card .primary-btn').trigger('click')
    await flushPromises()

    expect(apiClient.approveSendApproval).toHaveBeenCalledWith('req-1')
    expect(wrapper.findAll('.notification-row')).toHaveLength(0)
    expect(wrapper.find('.notification-list-pane .empty-body h3').text()).toBe('没有待审批的发信请求')
    expect(wrapper.find('.detail-head .status-chip').text()).toBe('已发送')
    expect(wrapper.find('.action-line.success-text').text()).toBe('已批准并发送。')
    expect(wrapper.find('.count-badge').exists()).toBe(false)
    expect(useMailboxAdminStore().pendingApprovalCount).toBe(0)
    expect(messageSuccess).toHaveBeenCalledWith('已批准并发送。')
  })

  it('rejects with an optional reason from the detail pane', async () => {
    allApprovals = [approval()]
    const wrapper = await mountPage()
    vi.mocked(apiClient.rejectSendApproval).mockResolvedValue(approval({
      status: 'REJECTED',
      decidedAt: '2026-12-07T10:00:00',
      rejectionReason: '内容不合适'
    }))

    await wrapper.find('.reject-input').setValue('内容不合适')
    await wrapper.find('.action-card .danger-btn').trigger('click')
    await flushPromises()

    expect(apiClient.rejectSendApproval).toHaveBeenCalledWith('req-1', { reason: '内容不合适' })
    expect(wrapper.find('.detail-head .status-chip').text()).toBe('已拒绝')
    expect(wrapper.find('.reason-line').text()).toContain('内容不合适')
    expect(wrapper.findAll('.notification-row')).toHaveLength(0)
  })

  it('shows all statuses in the all category and retries a failed approval', async () => {
    allApprovals = [
      approval({
        id: 'req-9',
        status: 'FAILED',
        subject: '发送失败的复盘',
        executionStatus: 'FAILED',
        executionError: 'SMTP 550'
      })
    ]
    const wrapper = await mountPage()

    expect(wrapper.findAll('.notification-row')).toHaveLength(0)
    await categoryButton(wrapper, '全部').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(apiClient.listSendApprovals).toHaveBeenCalledWith(
      expect.objectContaining({ status: 'ALL', page: 1 })
    )
    expect(wrapper.findAll('.notification-row')).toHaveLength(1)
    expect(wrapper.find('.notification-row .status-chip').text()).toBe('发送失败')
    expect(wrapper.find('.detail-head h2').text()).toBe('发送失败的复盘')

    vi.mocked(apiClient.retrySendApproval).mockResolvedValue(approval({
      id: 'req-9',
      status: 'SUBMITTED',
      subject: '发送失败的复盘',
      contentText: '请查收本季度复盘。'
    }))
    await wrapper.find('.action-card .primary-btn').trigger('click')
    await flushPromises()

    expect(apiClient.retrySendApproval).toHaveBeenCalledWith('req-9')
    expect(wrapper.find('.detail-head .status-chip').text()).toBe('已发送')
    expect(wrapper.find('.action-line.success-text').text()).toBe('已重新提交并发送。')
  })

  it('marks categories without a data source as not connected without fabricating rows', async () => {
    allApprovals = [approval()]
    const wrapper = await mountPage()
    const callsBefore = vi.mocked(apiClient.listSendApprovals).mock.calls.length

    await categoryButton(wrapper, 'Key 即将过期').trigger('click')
    await flushPromises()

    expect(wrapper.find('.notification-list-pane .empty-body h3').text()).toBe('数据源尚未接入')
    expect(wrapper.find('.detail-empty h2').text()).toBe('数据源尚未接入')
    expect(wrapper.findAll('.notification-row')).toHaveLength(0)
    expect(wrapper.text()).not.toContain('季度复盘')
    expect(vi.mocked(apiClient.listSendApprovals).mock.calls.length).toBe(callsBefore)
    expect(listNotificationEvents).not.toHaveBeenCalled()
  })

  it('lists sync failures and persists denial status through the notification API', async () => {
    vi.mocked(listNotificationEvents).mockImplementation(async category => ({
      records: [category === 'connection-failure' ? syncFailure : denial],
      total: 1
    }))
    vi.mocked(markNotificationEvent)
      .mockResolvedValueOnce({ ...denial, state: 'READ' })
      .mockResolvedValueOnce({ ...denial, state: 'HANDLED' })
    const wrapper = await mountPage()

    await categoryButton(wrapper, '连接或 API 失败').trigger('click')
    await flushPromises()
    expect(listNotificationEvents).toHaveBeenCalledWith('connection-failure', 0, 20)
    expect(wrapper.get('.detail-head').text()).toContain('writer@qq.com')

    await categoryButton(wrapper, '安全与访问').trigger('click')
    await flushPromises()
    expect(wrapper.get('.detail-head').text()).toContain('读取列表')
    await byButtonText(wrapper, '标为已读').trigger('click')
    await flushPromises()
    expect(markNotificationEvent).toHaveBeenCalledWith('deny:19', 'READ')
    expect(wrapper.get('.notification-row .status-chip').text()).toBe('已读')

    await byButtonText(wrapper, '标为已处理').trigger('click')
    await flushPromises()
    expect(markNotificationEvent).toHaveBeenCalledWith('deny:19', 'HANDLED')
    expect(wrapper.get('.notification-row .status-chip').text()).toBe('已处理')
  })

  it('includes approvals and events on the same All page', async () => {
    allApprovals = [approval()]
    vi.mocked(listNotificationEvents).mockResolvedValue({ records: [syncFailure, denial], total: 2 })
    const wrapper = await mountPage()
    await categoryButton(wrapper, '全部').trigger('click')
    await flushPromises()

    expect(listNotificationEvents).toHaveBeenCalledWith('all', 0, 19)
    expect(wrapper.findAll('.row-subject').map(row => row.text()))
      .toEqual(['季度复盘', '邮箱同步失败', 'Key 访问被拒绝'])
  })

  it('continues event pagination after the last approval', async () => {
    allApprovals = Array.from({ length: 19 }, (_, index) => approval({ id: `req-${index}` }))
    vi.mocked(listNotificationEvents).mockImplementation(async (_category, offset, limit) => ({
      records: [syncFailure, denial].slice(offset, offset + limit),
      total: 2
    }))
    const wrapper = await mountPage()
    await categoryButton(wrapper, '全部').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.notification-row')).toHaveLength(20)

    await byButtonText(wrapper, '下一页').trigger('click')
    await flushPromises()
    expect(listNotificationEvents).toHaveBeenLastCalledWith('all', 1, 20)
    expect(wrapper.findAll('.row-subject').map(row => row.text())).toEqual(['Key 访问被拒绝'])
  })

  it('renders a retryable list error and recovers on refresh', async () => {
    allApprovals = [approval()]
    vi.mocked(apiClient.listSendApprovals).mockImplementation(async (params = {}) => {
      if ((params.pageSize ?? 20) === 20) throw new Error('后端暂时不可用')
      return { records: [], total: 1, page: 1, pageSize: 1 }
    })

    const wrapper = await mountPage()
    expect(wrapper.find('.error-state').text()).toContain('后端暂时不可用')

    vi.mocked(apiClient.listSendApprovals).mockImplementation(async (params = {}) =>
      paged(allApprovals, params))
    await byButtonText(wrapper, '重试').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(wrapper.find('.error-state').exists()).toBe(false)
    expect(wrapper.findAll('.notification-row')).toHaveLength(1)
  })

  it('keeps approvals visible when the event source fails in the All category', async () => {
    allApprovals = [approval()]
    vi.mocked(listNotificationEvents).mockRejectedValue(new Error('事件源暂时不可用'))
    const wrapper = await mountPage()

    await categoryButton(wrapper, '全部').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(wrapper.findAll('.notification-row')).toHaveLength(1)
    expect(wrapper.find('.row-subject').text()).toBe('季度复盘')
    expect(wrapper.find('.partial-state').text()).toContain('部分数据源读取失败')
    expect(wrapper.find('.partial-state').text()).toContain('事件源暂时不可用')
  })

  it('keeps event notifications visible when the approval source fails in the All category', async () => {
    allApprovals = [approval()]
    vi.mocked(listNotificationEvents).mockResolvedValue({ records: [syncFailure], total: 1 })
    const wrapper = await mountPage()
    vi.mocked(apiClient.listSendApprovals).mockRejectedValue(new Error('审批源暂时不可用'))

    await categoryButton(wrapper, '全部').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(wrapper.findAll('.notification-row')).toHaveLength(1)
    expect(wrapper.find('.row-subject').text()).toBe('邮箱同步失败')
    expect(wrapper.find('.partial-state').text()).toContain('审批源暂时不可用')
    expect(wrapper.get('.detail-head').text()).toContain('writer@qq.com')
  })

  it('names failed key authentication instead of collapsing it into other actions', async () => {
    vi.mocked(listNotificationEvents).mockResolvedValue({
      records: [{ ...denial, id: 'deny:23', action: 'AUTHENTICATE' }],
      total: 1
    })
    const wrapper = await mountPage()
    await categoryButton(wrapper, '安全与访问').trigger('click')
    await flushPromises()

    expect(wrapper.find('.notification-row .row-meta').text()).toContain('认证失败')
    expect(wrapper.find('.notification-row .row-meta').text()).not.toContain('其他操作')
    expect(wrapper.get('.detail-head').text()).toContain('认证失败')
  })

  it('pages through approvals and downloads a detail attachment', async () => {
    allApprovals = Array.from({ length: 25 }, (_, index) => approval({
      id: `req-${index + 1}`,
      subject: `待审批 ${index + 1}`
    }))
    const wrapper = await mountPage()

    expect(wrapper.findAll('.notification-row')).toHaveLength(20)
    expect(wrapper.find('.pagination-row').text()).toContain('第 1 / 2 页')

    await byButtonText(wrapper, '下一页').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(apiClient.listSendApprovals).toHaveBeenCalledWith(
      expect.objectContaining({ status: 'PENDING', page: 2 })
    )
    expect(wrapper.findAll('.notification-row')).toHaveLength(5)

    await wrapper.find('.attachment-link').trigger('click')
    await flushPromises()
    expect(apiClient.downloadApprovalAttachment).toHaveBeenCalledWith('req-21', 3, 'report.pdf')
  })
})
