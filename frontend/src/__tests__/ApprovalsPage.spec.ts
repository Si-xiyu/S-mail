import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import ApprovalsPage from '../pages/ApprovalsPage.vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'
import type { SendApproval } from '../types/mail'

vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
}))

vi.mock('../api/client', () => ({
  listSendApprovals: vi.fn(),
  getSendApproval: vi.fn(),
  approveSendApproval: vi.fn(),
  rejectSendApproval: vi.fn(),
  retrySendApproval: vi.fn(),
  downloadApprovalAttachment: vi.fn()
}))

const approval = (overrides: Partial<SendApproval> = {}): SendApproval => ({
  id: 'req-5',
  status: 'PENDING',
  accountId: 1,
  accountEmail: 'writer@qq.com',
  apiKeyId: '11',
  to: ['alice@example.com'],
  cc: [],
  bcc: [],
  subject: '季度复盘',
  attachmentCount: 1,
  requestedAt: '2026-12-07T09:00:00',
  attempts: 0,
  ...overrides
})

const approvalDetail = (overrides: Partial<SendApproval> = {}): SendApproval => ({
  ...approval(),
  contentText: '请查收本季度复盘。',
  attachments: [{ id: 3, fileName: 'report.pdf', fileSize: 2048 }],
  ...overrides
})

const approvalPage = (records: SendApproval[] = [approval()]) => ({
  records,
  total: records.length,
  page: 1,
  pageSize: 20
})

const mountPage = () => mount(ApprovalsPage, {
  global: {
    stubs: {
      RouterLink: { props: ['to'], template: '<a :href="to" @click.prevent><slot /></a>' }
    }
  }
})

const buttonByText = (wrapper: ReturnType<typeof mountPage>, text: string) =>
  wrapper.findAll('button').find(button => button.text().includes(text))!

describe('ApprovalsPage', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    const store = useMailStore()
    store.user = { id: '7', email: 'owner@smartmail.local', name: 'Owner' }
    store.mailAccounts = [{
      id: 1,
      provider: 'QQ',
      email: 'writer@qq.com',
      connected: true,
      lastSyncedAt: '2026-12-07T08:00:00',
      syncError: null
    }]
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(approvalPage())
    vi.mocked(apiClient.getSendApproval).mockResolvedValue(approvalDetail())
  })

  it('loads the pending queue and shows request context', async () => {
    const wrapper = mountPage()
    await flushPromises()

    expect(apiClient.listSendApprovals).toHaveBeenCalledWith(expect.objectContaining({ status: 'PENDING' }))
    expect(wrapper.text()).toContain('发信审批')
    expect(wrapper.text()).toContain('季度复盘')
    expect(wrapper.text()).toContain('alice@example.com')
    expect(wrapper.text()).toContain('待审批')
    expect(wrapper.text()).toContain('1 项待审批')
    expect(useMailboxAdminStore().pendingApprovalCount).toBe(1)
  })

  it('keeps the global badge when the mailbox filter returns no pending requests', async () => {
    const wrapper = mountPage()
    await flushPromises()

    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(approvalPage([]))
    await wrapper.get('select[aria-label="按邮箱筛选"]').setValue('1')
    await flushPromises()

    expect(apiClient.listSendApprovals).toHaveBeenLastCalledWith(expect.objectContaining({ accountId: 1 }))
    expect(wrapper.text()).toContain('没有待审批的发信请求')
    expect(useMailboxAdminStore().pendingApprovalCount).toBe(1)
  })

  it('expands details and downloads an attachment', async () => {
    vi.mocked(apiClient.downloadApprovalAttachment).mockResolvedValue(undefined)
    const wrapper = mountPage()
    await flushPromises()

    await buttonByText(wrapper, '查看详情').trigger('click')
    await flushPromises()
    expect(apiClient.getSendApproval).toHaveBeenCalledWith('req-5')
    expect(wrapper.text()).toContain('请查收本季度复盘。')

    await wrapper.find('.attachment-link').trigger('click')
    await flushPromises()
    expect(apiClient.downloadApprovalAttachment).toHaveBeenCalledWith('req-5', 3, 'report.pdf')
  })

  it('approves a pending request in place', async () => {
    vi.mocked(apiClient.approveSendApproval).mockResolvedValue(approvalDetail({ status: 'SUBMITTED' }))
    const wrapper = mountPage()
    await flushPromises()

    await buttonByText(wrapper, '批准并发送').trigger('click')
    await flushPromises()

    expect(apiClient.approveSendApproval).toHaveBeenCalledWith('req-5')
    expect(wrapper.text()).toContain('已发送')
    expect(useMailboxAdminStore().pendingApprovalCount).toBe(0)
  })

  it('rejects with an optional reason', async () => {
    vi.mocked(apiClient.rejectSendApproval).mockResolvedValue(approvalDetail({
      status: 'REJECTED',
      rejectionReason: '内容还没确认'
    }))
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.find('select[aria-label="按状态筛选"]').setValue('ALL')
    await flushPromises()
    await wrapper.find('.reject-input').setValue('内容还没确认')
    await buttonByText(wrapper, '驳回').trigger('click')
    await flushPromises()

    expect(apiClient.rejectSendApproval).toHaveBeenCalledWith('req-5', { reason: '内容还没确认' })
    expect(wrapper.text()).toContain('已拒绝')
    expect(wrapper.text()).toContain('内容还没确认')
  })

  it('offers resubmit only for failed or unknown results', async () => {
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(approvalPage([approval({ status: 'FAILED' })]))
    vi.mocked(apiClient.retrySendApproval).mockResolvedValue(approvalDetail({ status: 'SUBMITTED' }))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('发送失败')
    await buttonByText(wrapper, '重新提交').trigger('click')
    await flushPromises()

    expect(apiClient.retrySendApproval).toHaveBeenCalledWith('req-5')
    expect(wrapper.text()).toContain('已发送')
  })

  it('switches status filter and shows an empty state', async () => {
    const wrapper = mountPage()
    await flushPromises()

    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(approvalPage([]))
    await wrapper.find('select[aria-label="按状态筛选"]').setValue('SUBMITTED')
    await flushPromises()

    expect(apiClient.listSendApprovals).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'SUBMITTED' }))
    expect(wrapper.text()).toContain('没有已发送的记录')
  })
})
