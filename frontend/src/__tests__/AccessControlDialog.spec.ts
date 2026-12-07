import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import AccessControlDialog from '../components/AccessControlDialog.vue'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'
import type { MailApiKey, SendApproval } from '../types/mail'

vi.mock('../api/client', () => ({
  listMailboxApiKeys: vi.fn(),
  issueMailboxApiKey: vi.fn(),
  revokeMailboxApiKey: vi.fn(),
  listSendApprovals: vi.fn(),
  approveSendApproval: vi.fn(),
  rejectSendApproval: vi.fn()
}))

const key = (overrides: Partial<MailApiKey> = {}): MailApiKey => ({
  id: 11,
  accountId: 1,
  name: 'review-agent',
  keyPrefix: 'smail_ab12',
  readEnabled: true,
  sendPolicy: 'APPROVAL',
  status: 'ACTIVE',
  createdAt: '2026-12-07T08:00:00',
  lastUsedAt: null,
  ...overrides
})

const approval = (overrides: Partial<SendApproval> = {}): SendApproval => ({
  id: 5,
  status: 'PENDING',
  accountId: 1,
  accountEmail: 'writer@qq.com',
  apiKeyId: 11,
  apiKeyName: 'review-agent',
  to: ['alice@example.com'],
  cc: [],
  bcc: [],
  subject: '季度复盘',
  contentText: '请查收本季度复盘。',
  attachments: [{ id: 3, fileName: 'report.pdf', fileSize: 2048 }],
  requestedAt: '2026-12-07T09:00:00',
  ...overrides
})

const mountDialog = (props: Record<string, unknown> = {}) => mount(AccessControlDialog, {
  props: { modelValue: true, ...props },
  global: {
    stubs: {
      'el-dialog': { template: '<div class="dialog-stub"><slot /></div>' }
    }
  }
})

const buttonByText = (wrapper: ReturnType<typeof mountDialog>, text: string) =>
  wrapper.findAll('button').find(button => button.text().includes(text))!

describe('AccessControlDialog', () => {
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
    vi.mocked(apiClient.listMailboxApiKeys).mockResolvedValue([key()])
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue([approval()])
  })

  it('lists keys with per-key read and send permissions', async () => {
    const wrapper = mountDialog()
    await flushPromises()

    expect(wrapper.text()).toContain('review-agent')
    expect(wrapper.text()).toContain('可读取')
    expect(wrapper.text()).toContain('逐封审批')
    expect(apiClient.listMailboxApiKeys).toHaveBeenCalledWith(1)
  })

  it('issues a key with an independent send policy and shows the full key once', async () => {
    vi.mocked(apiClient.issueMailboxApiKey).mockResolvedValue({
      key: key({ id: 12, name: 'sender-agent', sendPolicy: 'ALLOWED', keyPrefix: 'smail_cd34' }),
      plaintextKey: 'smail_cd34_full_secret'
    })

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[placeholder="例如 review-agent"]').setValue('sender-agent')
    await wrapper.find('input[type="radio"][value="ALLOWED"]').setValue(true)
    await buttonByText(wrapper, '签发 Key').trigger('click')
    await flushPromises()

    expect(apiClient.issueMailboxApiKey).toHaveBeenCalledWith(1, {
      name: 'sender-agent',
      readEnabled: true,
      sendPolicy: 'ALLOWED'
    })
    expect(wrapper.text()).toContain('smail_cd34_full_secret')
    expect(wrapper.text()).toContain('关闭后无法再次查看')
  })

  it('revokes one key without touching the others', async () => {
    vi.mocked(apiClient.listMailboxApiKeys).mockResolvedValue([
      key(),
      key({ id: 13, name: 'reader-agent', readEnabled: true, sendPolicy: 'DISABLED' }),
      key({ id: 14, name: 'admin-agent', sendPolicy: 'ALLOWED' })
    ])
    vi.mocked(apiClient.revokeMailboxApiKey).mockResolvedValue(undefined)

    const wrapper = mountDialog()
    await flushPromises()

    const reviewRow = wrapper.findAll('.key-row').find(row => row.text().includes('review-agent'))!
    await reviewRow.find('button').trigger('click')
    await reviewRow.findAll('button').find(button => button.text().includes('确认撤销'))!.trigger('click')
    await flushPromises()

    expect(apiClient.revokeMailboxApiKey).toHaveBeenCalledWith(1, 11)
    expect(wrapper.text()).toContain('已撤销的 Key')
    expect(wrapper.text()).toContain('reader-agent')
    expect(wrapper.text()).toContain('admin-agent')
  })

  it('shows the concrete mail and approves it', async () => {
    vi.mocked(apiClient.approveSendApproval).mockResolvedValue(approval({ status: 'SENT' }))

    const wrapper = mountDialog({ initialTab: 'approvals' })
    await flushPromises()

    expect(wrapper.text()).toContain('季度复盘')
    expect(wrapper.text()).toContain('alice@example.com')
    expect(wrapper.text()).toContain('待审批')

    await buttonByText(wrapper, '查看详情').trigger('click')
    expect(wrapper.text()).toContain('请查收本季度复盘。')
    expect(wrapper.text()).toContain('report.pdf')

    await buttonByText(wrapper, '批准并发送').trigger('click')
    await flushPromises()

    expect(apiClient.approveSendApproval).toHaveBeenCalledWith(5)
    expect(wrapper.text()).toContain('已发送')
  })

  it('rejects a pending approval with an optional reason', async () => {
    vi.mocked(apiClient.rejectSendApproval).mockResolvedValue(approval({
      status: 'REJECTED',
      rejectionReason: '语气需要调整'
    }))

    const wrapper = mountDialog({ initialTab: 'approvals' })
    await flushPromises()

    await wrapper.find('input[placeholder="拒绝原因（可选）"]').setValue('语气需要调整')
    await buttonByText(wrapper, '拒绝').trigger('click')
    await flushPromises()

    expect(apiClient.rejectSendApproval).toHaveBeenCalledWith(5, { reason: '语气需要调整' })
    expect(wrapper.text()).toContain('已拒绝')
    expect(wrapper.text()).toContain('语气需要调整')
  })

  it('uses the selected mailbox when opening from the account entry', async () => {
    const store = useMailStore()
    store.mailAccounts.push({
      id: 2,
      provider: 'GMAIL',
      email: 'owner@gmail.com',
      connected: true,
      lastSyncedAt: null,
      syncError: null
    })

    mountDialog({ initialAccountId: 2 })
    await flushPromises()

    expect(apiClient.listMailboxApiKeys).toHaveBeenCalledWith(2)
  })

  it('keeps pending approval count available for sidebar and top bar', async () => {
    mountDialog()
    await flushPromises()

    const adminStore = useMailboxAdminStore()
    expect(adminStore.pendingApprovalCount).toBe(1)
  })
})
