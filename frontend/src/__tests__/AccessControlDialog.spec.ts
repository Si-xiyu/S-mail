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
  getSendApproval: vi.fn(),
  approveSendApproval: vi.fn(),
  rejectSendApproval: vi.fn(),
  retrySendApproval: vi.fn(),
  downloadApprovalAttachment: vi.fn(),
  listNativeMailboxes: vi.fn(),
  createNativeMailbox: vi.fn(),
  deleteNativeMailbox: vi.fn(),
  listBots: vi.fn()
}))

const key = (overrides: Partial<MailApiKey> = {}): MailApiKey => ({
  id: 11,
  accountId: 1,
  name: 'review-agent',
  keyPrefix: 'smail_ab12',
  readEnabled: true,
  sendPolicy: 'APPROVAL_REQUIRED',
  status: 'ACTIVE',
  createdAt: '2026-12-07T08:00:00',
  lastUsedAt: null,
  ...overrides
})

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
    vi.mocked(apiClient.listBots).mockResolvedValue([
      { id: 'builtin-assistant', name: 'SMail 助手', description: '内置邮件助手' }
    ])
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(approvalPage())
    vi.mocked(apiClient.getSendApproval).mockResolvedValue(approvalDetail())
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

  it('shows the declared Bot or external use on each key row', async () => {
    vi.mocked(apiClient.listMailboxApiKeys).mockResolvedValue([
      key({ id: 11, name: 'bound-agent', bot: { botId: 'builtin-assistant', name: 'SMail 助手' } }),
      key({ id: 12, name: 'external-agent', bot: null })
    ])

    const wrapper = mountDialog()
    await flushPromises()

    const boundRow = wrapper.findAll('.key-row').find(row => row.text().includes('bound-agent'))!
    const externalRow = wrapper.findAll('.key-row').find(row => row.text().includes('external-agent'))!
    expect(boundRow.text()).toContain('SMail 助手')
    expect(externalRow.text()).toContain('外部')
    expect(apiClient.listBots).toHaveBeenCalled()
  })

  it('issues a key with an explicit optional Bot binding', async () => {
    vi.mocked(apiClient.issueMailboxApiKey).mockResolvedValue({
      key: key({
        id: 15,
        name: 'bot-agent',
        bot: { botId: 'builtin-assistant', name: 'SMail 助手' }
      }),
      plaintextKey: 'smk_bot_secret'
    })

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[placeholder="例如 review-agent"]').setValue('bot-agent')
    await wrapper.find('select[aria-label="绑定内置 Bot"]').setValue('builtin-assistant')
    await buttonByText(wrapper, '签发 Key').trigger('click')
    await flushPromises()

    expect(apiClient.issueMailboxApiKey).toHaveBeenCalledWith(1, {
      name: 'bot-agent',
      readEnabled: true,
      sendPolicy: 'APPROVAL_REQUIRED',
      botId: 'builtin-assistant'
    })
    expect(wrapper.text()).toContain('smk_bot_secret')
  })

  it('drops a stale Bot selection when switching mailboxes', async () => {
    const store = useMailStore()
    store.mailAccounts.push({
      id: 2,
      provider: 'GMAIL',
      email: 'owner@gmail.com',
      connected: true,
      lastSyncedAt: null,
      syncError: null
    })
    vi.mocked(apiClient.issueMailboxApiKey).mockResolvedValue({
      key: key({ id: 16, accountId: 2, name: 'mailbox-two' }),
      plaintextKey: 'smk_mailbox_two'
    })

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('select[aria-label="绑定内置 Bot"]').setValue('builtin-assistant')
    await wrapper.find('select[aria-label="选择要管理 Key 的邮箱"]').setValue('2')
    await wrapper.find('input[placeholder="例如 review-agent"]').setValue('mailbox-two')
    await buttonByText(wrapper, '签发 Key').trigger('click')
    await flushPromises()

    expect(apiClient.issueMailboxApiKey).toHaveBeenCalledWith(2, {
      name: 'mailbox-two',
      readEnabled: true,
      sendPolicy: 'APPROVAL_REQUIRED'
    })
  })

  it('clears an unavailable Bot selection when the dialog is reopened', async () => {
    vi.mocked(apiClient.listBots)
      .mockResolvedValueOnce([{ id: 'builtin-assistant', name: 'SMail 助手', description: '内置邮件助手' }])
      .mockResolvedValueOnce([])

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('select[aria-label="绑定内置 Bot"]').setValue('builtin-assistant')
    expect((wrapper.find('select[aria-label="绑定内置 Bot"]').element as HTMLSelectElement).value)
      .toBe('builtin-assistant')

    await wrapper.setProps({ modelValue: false })
    await flushPromises()
    await wrapper.setProps({ modelValue: true })
    await flushPromises()

    expect((wrapper.find('select[aria-label="绑定内置 Bot"]').element as HTMLSelectElement).value).toBe('')
  })

  it('revokes one key without touching the others', async () => {
    vi.mocked(apiClient.listMailboxApiKeys).mockResolvedValue([
      key(),
      key({ id: 13, name: 'reader-agent', readEnabled: true, sendPolicy: 'FORBIDDEN' }),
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
    vi.mocked(apiClient.approveSendApproval).mockResolvedValue(approvalDetail({ status: 'SUBMITTED' }))

    const wrapper = mountDialog({ initialTab: 'approvals' })
    await flushPromises()
    await useMailboxAdminStore().loadApprovals('ALL')
    await flushPromises()

    expect(wrapper.text()).toContain('季度复盘')
    expect(wrapper.text()).toContain('alice@example.com')
    expect(wrapper.text()).toContain('待审批')

    await buttonByText(wrapper, '查看详情').trigger('click')
    await flushPromises()
    expect(apiClient.getSendApproval).toHaveBeenCalledWith('req-5')
    expect(wrapper.text()).toContain('请查收本季度复盘。')
    expect(wrapper.text()).toContain('report.pdf')

    await buttonByText(wrapper, '批准并发送').trigger('click')
    await flushPromises()

    expect(apiClient.approveSendApproval).toHaveBeenCalledWith('req-5')
    expect(wrapper.find('.status-chip').text()).toContain('已发送')
  })

  it('rejects a pending approval with an optional reason', async () => {
    vi.mocked(apiClient.rejectSendApproval).mockResolvedValue(approvalDetail({
      status: 'REJECTED',
      rejectionReason: '语气需要调整'
    }))

    const wrapper = mountDialog({ initialTab: 'approvals' })
    await flushPromises()
    await useMailboxAdminStore().loadApprovals('ALL')
    await flushPromises()

    await wrapper.find('input[placeholder="拒绝原因（可选）"]').setValue('语气需要调整')
    await buttonByText(wrapper, '拒绝').trigger('click')
    await flushPromises()

    expect(apiClient.rejectSendApproval).toHaveBeenCalledWith('req-5', { reason: '语气需要调整' })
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

  it('does not clear the pending badge when viewing another approval filter', async () => {
    vi.mocked(apiClient.listSendApprovals).mockImplementation(async (params = {}) => {
      if (params.status === 'SUBMITTED') return approvalPage([])
      return approvalPage()
    })

    mountDialog()
    await flushPromises()
    const adminStore = useMailboxAdminStore()
    expect(adminStore.pendingApprovalCount).toBe(1)

    await adminStore.loadApprovals('SUBMITTED')
    expect(adminStore.pendingApprovalCount).toBe(1)
  })

  it('does not show a late issued key on another mailbox', async () => {
    const store = useMailStore()
    store.mailAccounts.push({
      id: 2,
      provider: 'GMAIL',
      email: 'owner@gmail.com',
      connected: true,
      lastSyncedAt: null,
      syncError: null
    })
    let resolveIssue!: (value: Awaited<ReturnType<typeof apiClient.issueMailboxApiKey>>) => void
    vi.mocked(apiClient.issueMailboxApiKey).mockReturnValue(new Promise(resolve => {
      resolveIssue = resolve
    }))

    const wrapper = mountDialog()
    await flushPromises()
    await wrapper.find('input[placeholder="例如 review-agent"]').setValue('late-agent')
    await buttonByText(wrapper, '签发 Key').trigger('click')
    await wrapper.find('select[aria-label="选择要管理 Key 的邮箱"]').setValue('2')

    resolveIssue({
      key: key({ id: 99, accountId: 1, name: 'late-agent' }),
      plaintextKey: 'smk_late_secret'
    })
    await flushPromises()

    expect(wrapper.text()).not.toContain('smk_late_secret')
  })

  it('keeps the one-time key visible even if a list request starts during issue', async () => {
    let resolveIssue!: (value: Awaited<ReturnType<typeof apiClient.issueMailboxApiKey>>) => void
    vi.mocked(apiClient.issueMailboxApiKey).mockReturnValue(new Promise(resolve => {
      resolveIssue = resolve
    }))
    vi.mocked(apiClient.listMailboxApiKeys).mockResolvedValue([])

    const wrapper = mountDialog()
    await flushPromises()
    await wrapper.find('input[placeholder="例如 review-agent"]').setValue('slow-agent')
    await buttonByText(wrapper, '签发 Key').trigger('click')
    await useMailboxAdminStore().loadApiKeys(1)

    resolveIssue({
      key: key({ id: 98, name: 'slow-agent' }),
      plaintextKey: 'smk_slow_secret'
    })
    await flushPromises()

    expect(wrapper.text()).toContain('smk_slow_secret')
  })

  it('rejects a key response for a different mailbox', async () => {
    vi.mocked(apiClient.issueMailboxApiKey).mockResolvedValue({
      key: key({ id: 97, accountId: 2, name: 'wrong-mailbox' }),
      plaintextKey: 'smk_wrong_secret'
    })
    const adminStore = useMailboxAdminStore()

    await expect(adminStore.issueApiKey(1, {
      name: 'wrong-mailbox',
      readEnabled: true,
      sendPolicy: 'APPROVAL_REQUIRED'
    })).rejects.toThrow('不属于当前邮箱')
    expect(adminStore.lastIssuedKey).toBeNull()
  })

  it('offers retry for a failed approval', async () => {
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(approvalPage([approval({ status: 'FAILED' })]))
    vi.mocked(apiClient.retrySendApproval).mockResolvedValue(approvalDetail({ status: 'SUBMITTING' }))

    const wrapper = mountDialog({ initialTab: 'approvals' })
    await flushPromises()
    await buttonByText(wrapper, '确认重新提交').trigger('click')
    await flushPromises()

    expect(apiClient.retrySendApproval).toHaveBeenCalledWith('req-5')
    expect(wrapper.text()).toContain('正在提交')
  })

  it('downloads an approval attachment from the detail view', async () => {
    vi.mocked(apiClient.downloadApprovalAttachment).mockResolvedValue(undefined)

    const wrapper = mountDialog({ initialTab: 'approvals' })
    await flushPromises()
    await buttonByText(wrapper, '查看详情').trigger('click')
    await flushPromises()
    await wrapper.find('.attachment-link').trigger('click')
    await flushPromises()

    expect(apiClient.downloadApprovalAttachment).toHaveBeenCalledWith('req-5', 3, 'report.pdf')
  })

  it('discards a stale native list after a create finishes', async () => {
    let resolveList!: (value: Awaited<ReturnType<typeof apiClient.listNativeMailboxes>>) => void
    vi.mocked(apiClient.listNativeMailboxes).mockReturnValue(new Promise(resolve => {
      resolveList = resolve
    }))
    vi.mocked(apiClient.createNativeMailbox).mockResolvedValue({
      id: 12,
      accountId: 12,
      address: 'review@smail.local',
      status: 'ACTIVE',
      createdAt: '2026-12-07T08:00:00'
    })

    const adminStore = useMailboxAdminStore()
    const stale = adminStore.loadNativeMailboxes()
    await adminStore.createNativeMailbox({ localPart: 'review' })
    resolveList([])
    await stale

    expect(adminStore.nativeMailboxes.map(item => item.id)).toEqual([12])
  })

  it('discards stale approvals after deleting the native mailbox', async () => {
    let resolveApprovals!: (value: Awaited<ReturnType<typeof apiClient.listSendApprovals>>) => void
    vi.mocked(apiClient.listSendApprovals).mockReturnValue(new Promise(resolve => {
      resolveApprovals = resolve
    }))
    vi.mocked(apiClient.deleteNativeMailbox).mockResolvedValue({
      id: 12,
      address: 'review@smail.local',
      status: 'DELETED',
      alreadyDeleted: false,
      deletedAt: '2026-12-07T09:00:00'
    })

    const adminStore = useMailboxAdminStore()
    adminStore.nativeMailboxes = [{
      id: 12,
      accountId: 12,
      address: 'review@smail.local',
      status: 'ACTIVE',
      createdAt: '2026-12-07T08:00:00'
    }]
    const stale = adminStore.loadApprovals('PENDING')
    await adminStore.deleteNativeMailbox(12, 'review@smail.local')
    resolveApprovals(approvalPage())
    await stale

    expect(adminStore.approvals).toEqual([])
    expect(adminStore.pendingApprovalCount).toBe(0)
  })

  it('resets native loading when deletion fails while a list is in flight', async () => {
    let resolveList!: (value: Awaited<ReturnType<typeof apiClient.listNativeMailboxes>>) => void
    vi.mocked(apiClient.listNativeMailboxes).mockReturnValue(new Promise(resolve => {
      resolveList = resolve
    }))
    vi.mocked(apiClient.deleteNativeMailbox).mockRejectedValue(new Error('delete failed'))

    const adminStore = useMailboxAdminStore()
    adminStore.nativeMailboxes = [{
      id: 12,
      accountId: 12,
      address: 'review@smail.local',
      status: 'ACTIVE',
      createdAt: '2026-12-07T08:00:00'
    }]
    const stale = adminStore.loadNativeMailboxes()
    await expect(adminStore.deleteNativeMailbox(12, 'review@smail.local')).rejects.toThrow('delete failed')
    expect(adminStore.nativeLoading).toBe(false)

    resolveList([])
    await stale
    expect(adminStore.nativeMailboxes.map(item => item.id)).toEqual([12])
  })

  it('does not fall back to another mailbox when the requested target is missing', async () => {
    const wrapper = mountDialog({ initialAccountId: 34 })
    await flushPromises()

    expect(apiClient.listMailboxApiKeys).not.toHaveBeenCalledWith(1)
    expect(wrapper.text()).toContain('目标邮箱还没有出现在账号列表')
  })

  it('does not let a slow list overwrite an approval decision', async () => {
    let resolveStale!: (value: Awaited<ReturnType<typeof apiClient.listSendApprovals>>) => void
    vi.mocked(apiClient.listSendApprovals)
      .mockResolvedValueOnce(approvalPage())
      .mockReturnValueOnce(new Promise(resolve => { resolveStale = resolve }))
    vi.mocked(apiClient.approveSendApproval).mockResolvedValue(approvalDetail({ status: 'SUBMITTED' }))

    const adminStore = useMailboxAdminStore()
    await adminStore.loadApprovals('PENDING')
    const staleLoad = adminStore.loadApprovals('PENDING')
    await adminStore.approve('req-5')

    resolveStale(approvalPage())
    await staleLoad

    expect(adminStore.approvals).toEqual([])
    expect(adminStore.pendingApprovalCount).toBe(0)
  })

  it('discards a late approval response after the session is reset', async () => {
    let resolveList!: (value: Awaited<ReturnType<typeof apiClient.listSendApprovals>>) => void
    vi.mocked(apiClient.listSendApprovals).mockReturnValue(new Promise(resolve => {
      resolveList = resolve
    }))
    const adminStore = useMailboxAdminStore()
    const pending = adminStore.loadApprovals('PENDING')
    adminStore.reset()
    resolveList(approvalPage())
    await pending

    expect(adminStore.approvals).toEqual([])
    expect(adminStore.pendingApprovalCount).toBe(0)
  })

  it('selects the requested mailbox after the account list finishes loading', async () => {
    const store = useMailStore()
    store.mailAccounts = []

    mountDialog({ initialAccountId: 2 })
    await flushPromises()
    expect(apiClient.listMailboxApiKeys).not.toHaveBeenCalled()

    store.mailAccounts = [{
      id: 2,
      provider: 'GMAIL',
      email: 'owner@gmail.com',
      connected: true,
      lastSyncedAt: null,
      syncError: null
    }]
    await flushPromises()

    expect(apiClient.listMailboxApiKeys).toHaveBeenCalledWith(2)
  })
})
