import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
import TopBar from '../components/TopBar.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, ProviderCapabilities } from '../types/mail'

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() })
}))

const CAPS: ProviderCapabilities = {
  available: true,
  phaseHint: 'Phase 3 (已启用)',
  displayName: 'QQ 邮箱 / IMAP·SMTP',
  description: 'IMAP/SMTP',
  supportsOAuth: false,
  supportsImapSmtp: true,
  supportsSelfProvision: false,
  supportsIncrementalSync: true,
  supportsThreads: false,
  supportsLabels: false,
  supportsFolders: true,
  supportsSend: true
}

function makeExternalAccount(overrides: Partial<MailAccount> = {}): MailAccount {
  return {
    id: 5,
    providerType: 'IMAP_SMTP',
    providerAccountId: 'imap_5',
    emailAddress: 'qq-user@qq.com',
    displayName: '我的QQ邮箱',
    status: 'ACTIVE',
    syncStatus: 'IDLE',
    isDefault: false,
    unreadCount: 2,
    capabilities: CAPS,
    ...overrides
  }
}

vi.mock('../api/client', () => ({
  getMailDetailByItem: vi.fn(),
  getWorkspaceMailItemDetail: vi.fn(),
  getMailThread: vi.fn().mockResolvedValue([]),
  markMailRead: vi.fn().mockResolvedValue(undefined),
  moveMail: vi.fn().mockResolvedValue(undefined),
  batchMove: vi.fn().mockResolvedValue(undefined),
  searchMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 0, newMailCount: 0, inboxCount: 0, junkCount: 0, unreadByLabel: {}, cursor: ''
  }),
  syncMailAccount: vi.fn().mockResolvedValue({
    accountId: 5, status: 'ACTIVE', syncStatus: 'IDLE', fetchedCount: 3, message: 'OK', syncedAt: '2026-12-07T14:00:00'
  }),
  getMailAccounts: vi.fn().mockResolvedValue([]),
  getDailyBriefing: vi.fn().mockResolvedValue({
    mailCount: 1, unreadCount: 1, overview: 'ok', highlights: [], todos: [],
    mode: 'rules-fallback', provider: 'RULES', model: 'deterministic-rules-v2'
  })
}))

describe('Phase 5 AI Unified Inbox UX', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    setActivePinia(createPinia())
  })

  it('MailList shows auth warning banner, sync button, source badge, and archive quick action', async () => {
    const store = useMailStore()
    store.accounts = [
      makeExternalAccount({ status: 'AUTH_EXPIRED', lastError: '授权码已失效' }),
      makeExternalAccount({ id: 6, emailAddress: 'qq2@qq.com', status: 'ACTIVE' })
    ]
    store.mailboxItems = [
      {
        itemId: 101,
        mailId: 201,
        senderEmail: 'friend@example.com',
        subject: 'Unified Inbox Item',
        preview: 'Hello from QQ',
        folder: 'INBOX',
        read: true,
        starred: false,
        priority: 'NORMAL',
        hasAttachment: false,
        receivedAt: '2026-12-07T12:00:00',
        accountId: 6,
        accountEmail: 'qq2@qq.com',
        providerType: 'IMAP_SMTP'
      }
    ]
    store.total = 1

    const wrapper = mount(MailList, {
      global: { stubs: { DailyBriefingCard: true } }
    })

    expect(wrapper.text()).toContain('授权已失效')
    expect(wrapper.text()).toContain('[IMAP] qq2@qq.com')

    await wrapper.find('.account-warning-banner button').trigger('click')
    expect(wrapper.emitted('openSettings')).toBeTruthy()

    const archiveBtn = wrapper.find('.row-actions button[title="归档"]')
    expect(archiveBtn.exists()).toBe(true)
    await archiveBtn.trigger('click')
    await flushPromises()
    expect(apiClient.moveMail).toHaveBeenCalledWith(101, 'ARCHIVE')

    await wrapper.find('button.sync-external-btn').trigger('click')
    await flushPromises()
    expect(apiClient.syncMailAccount).toHaveBeenCalledWith(6)
  })

  it('MailDetailDrawer resolves external recipient when replying to own sent mail and passes accountId selector', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: 'Demo' }
    store.accounts = [makeExternalAccount()]
    vi.mocked(apiClient.getMailDetailByItem).mockResolvedValue({
      mailId: 500,
      itemId: 55,
      messageNo: 'SM-500',
      senderEmail: 'qq-user@qq.com',
      subject: 'Project Notice',
      contentText: 'Sent from QQ box',
      contentHtml: null,
      folder: 'SENT',
      read: true,
      starred: false,
      priority: 'NORMAL',
      sentAt: '2026-12-07T11:00:00',
      recipients: ['qq-user@qq.com', 'partner@example.com'],
      attachments: [],
      aiResults: []
    })
    vi.mocked(apiClient.getWorkspaceMailItemDetail).mockResolvedValue({
      itemId: 55,
      mailId: 500,
      folder: 'SENT',
      senderEmail: 'qq-user@qq.com',
      recipients: ['qq-user@qq.com', 'partner@example.com'],
      subject: 'Project Notice',
      contentText: 'Sent from QQ box',
      contentHtml: null,
      read: true,
      starred: false,
      priority: 'NORMAL',
      analysis: {
        status: 'SUCCEEDED',
        summary: [],
        category: { id: null, name: 'Other', color: '#64748b' },
        categories: [],
        junk: false,
        riskLevel: 'LOW',
        riskHints: [],
        priorityScore: null
      },
      attachments: [],
      agent: { currentMailAgentAvailable: true },
      sentAt: '2026-12-07T11:00:00',
      accountId: 5,
      accountEmail: 'qq-user@qq.com',
      providerType: 'IMAP_SMTP'
    })

    const wrapper = mount(MailDetailDrawer, {
      props: { itemId: 55, inline: true },
      global: { stubs: { PreSendCheckModal: true } }
    })
    await flushPromises()

    const replyBtn = wrapper.findAll('.reply-actions button').find(b => b.text().includes('回复'))
    await replyBtn?.trigger('click')

    const toInput = wrapper.find('.reply-panel input')
    expect((toInput.element as HTMLInputElement).value).toBe('partner@example.com')
    const accountSelect = wrapper.find('select.reply-from-select')
    expect(accountSelect.exists()).toBe(true)
    expect((accountSelect.element as HTMLSelectElement).value).toBe('5')
  })

  it('TopBar passes selected accountId and ARCHIVE folder to searchMailbox and store scopes dailyBriefing by activeAccountId', async () => {
    const store = useMailStore()
    store.accounts = [makeExternalAccount()]

    const wrapper = mount(TopBar)
    await wrapper.find('button.filter-toggle').trigger('click')

    const selects = wrapper.findAll('.advanced-panel select')
    await selects[0].setValue('5')
    await selects[1].setValue('ARCHIVE')
    await wrapper.find('.advanced-actions button.apply-btn').trigger('click')
    await flushPromises()

    expect(apiClient.searchMailbox).toHaveBeenCalledWith(expect.objectContaining({
      accountId: 5,
      folder: 'ARCHIVE'
    }))

    store.activeAccountId = 5
    await store.generateDailyBriefing()
    expect(apiClient.getDailyBriefing).toHaveBeenCalledWith(5)
  })
})
