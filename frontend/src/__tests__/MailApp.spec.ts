import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import DailyBriefingCard from '../components/DailyBriefingCard.vue'
import GlobalAgentDrawer from '../components/GlobalAgentDrawer.vue'
import MailApp from '../pages/MailApp.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, MailDetail, MailboxItem } from '../types/mail'

vi.mock('../api/client', () => ({
  listMailAccounts: vi.fn(),
  pollNotifications: vi.fn(),
  getWorkspaceViews: vi.fn(),
  listWorkspaceMailItems: vi.fn(),
  listMailbox: vi.fn(),
  searchMailbox: vi.fn(),
  getMailDetailByItem: vi.fn(),
  getWorkspaceMailItemDetail: vi.fn(),
  getMailThread: vi.fn(),
  listCategories: vi.fn(),
  listSendApprovals: vi.fn()
}))

const accounts: MailAccount[] = [
  { id: 1, provider: 'QQ', email: 'writer@qq.com', connected: true, lastSyncedAt: null, syncError: null },
  { id: 8, provider: 'GMAIL', email: 'other@gmail.com', connected: true, lastSyncedAt: null, syncError: null }
]

const item = (overrides: Partial<MailboxItem> = {}): MailboxItem => ({
  itemId: 21,
  mailId: 101,
  senderEmail: 'alice@example.com',
  subject: '季度复盘',
  preview: '请查收本季度复盘。',
  folder: 'INBOX',
  read: true,
  starred: false,
  priority: 'NORMAL',
  hasAttachment: false,
  receivedAt: '2026-12-07T09:00:00',
  accountId: 1,
  accountEmail: 'writer@qq.com',
  ...overrides
})

const detailFor = (itemId: number, accountId: number): MailDetail => ({
  itemId,
  mailId: itemId + 80,
  messageNo: `msg-${itemId}`,
  senderEmail: 'alice@example.com',
  replyTo: 'alice@example.com',
  subject: `邮件 ${itemId}`,
  contentText: '正文',
  contentHtml: null,
  folder: 'INBOX',
  read: true,
  starred: false,
  priority: 'NORMAL',
  sentAt: '2026-12-07T09:00:00',
  recipients: ['writer@qq.com'],
  attachments: [],
  aiResults: [],
  accountId,
  accountEmail: accountId === 1 ? 'writer@qq.com' : 'other@gmail.com'
})

const emptyPage = { records: [] as MailboxItem[], total: 0, page: 1, pageSize: 20 }

const makeRouter = async (path: string) => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      {
        path: '/mail/core/:accountId?/:folder?/:itemId?',
        name: 'mail-core',
        component: MailApp,
        meta: { space: 'core' }
      },
      { path: '/mail/agent-mail', component: { template: '<div />' }, meta: { space: 'agent-mail' } },
      { path: '/mail/bots', component: { template: '<div />' }, meta: { space: 'bots' } },
      { path: '/mail/notifications', component: { template: '<div />' }, meta: { space: 'notifications' } }
    ]
  })
  await router.push(path)
  await router.isReady()
  return router
}

const mountApp = async (path: string, options: { withUser?: boolean } = {}) => {
  const pinia = createPinia()
  setActivePinia(pinia)
  const store = useMailStore()
  store.user = options.withUser ? { id: '1', email: 'owner@smartmail.local', name: 'Owner' } : null
  store.userSettings.aiEnabled = true
  store.mailAccounts = accounts
  store.currentLabel = 'INBOX'
  const router = await makeRouter(path)
  const wrapper = mount(MailApp, {
    global: {
      plugins: [pinia, router],
      stubs: {
        AccessControlDialog: true,
        ComposeDialog: true,
        HelpDialog: true,
        MailAccountsDialog: true,
        NativeMailboxDialog: true,
        SettingsDialog: true
      }
    }
  })
  await flushPromises()
  return { wrapper, store, router }
}

const storage = new Map<string, string>()

describe('MailApp route-level entry points', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    storage.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => storage.set(key, value),
      removeItem: (key: string) => storage.delete(key),
      clear: () => storage.clear()
    })
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue(accounts)
    vi.mocked(apiClient.pollNotifications).mockResolvedValue({
      unreadCount: 0,
      newMailCount: 0,
      inboxCount: 0,
      junkCount: 0,
      unreadByLabel: {},
      cursor: 'cursor'
    })
    vi.mocked(apiClient.getWorkspaceViews).mockResolvedValue({ views: [], folders: [], categories: [] })
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue(emptyPage)
    vi.mocked(apiClient.listMailbox).mockResolvedValue(emptyPage)
    vi.mocked(apiClient.searchMailbox).mockResolvedValue(emptyPage)
    vi.mocked(apiClient.getMailDetailByItem).mockResolvedValue(detailFor(21, 1))
    vi.mocked(apiClient.getWorkspaceMailItemDetail).mockResolvedValue(null as never)
    vi.mocked(apiClient.getMailThread).mockResolvedValue([])
    vi.mocked(apiClient.listCategories).mockResolvedValue([])
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue(emptyPage as never)
  })

  afterEach(() => vi.unstubAllGlobals())

  it('resolves an account for a briefing item before navigating', async () => {
    vi.mocked(apiClient.getMailDetailByItem).mockResolvedValue(detailFor(21, 8))
    const { wrapper, router } = await mountApp('/mail/core/1/INBOX')

    const briefing = wrapper.findComponent(DailyBriefingCard)
    expect(briefing.exists()).toBe(true)
    briefing.vm.$emit('selectMail', 21)
    await flushPromises()

    expect(router.currentRoute.value.fullPath).toBe('/mail/core/8/INBOX/21')
  })

  it('resolves an account for a global assistant item before navigating', async () => {
    vi.mocked(apiClient.getMailDetailByItem).mockResolvedValue(detailFor(21, 8))
    const { wrapper, router } = await mountApp('/mail/core/1/INBOX')

    const assistant = wrapper.findComponent(GlobalAgentDrawer)
    expect(assistant.exists()).toBe(true)
    assistant.vm.$emit('openItem', 21)
    await flushPromises()

    expect(router.currentRoute.value.fullPath).toBe('/mail/core/8/INBOX/21')
  })

  it('keeps the unresolved fallback empty while polling', async () => {
    vi.mocked(apiClient.pollNotifications).mockResolvedValue({
      unreadCount: 3,
      newMailCount: 2,
      inboxCount: 2,
      junkCount: 0,
      unreadByLabel: { INBOX: 2 },
      cursor: 'cursor'
    })
    const { store, router } = await mountApp('/mail/core?unresolvedItem=21', { withUser: true })

    expect(router.currentRoute.value.fullPath).toBe('/mail/core?unresolvedItem=21')
    expect(store.mailboxItems).toEqual([])
    expect(apiClient.pollNotifications).not.toHaveBeenCalled()
    expect(apiClient.listMailbox).not.toHaveBeenCalled()
    expect(apiClient.listWorkspaceMailItems).not.toHaveBeenCalled()
  })

  it('keeps the list visible when detail fails and leaves detail state alone during list loads', async () => {
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({ ...emptyPage, records: [item()], total: 1 })
    vi.mocked(apiClient.getMailDetailByItem).mockRejectedValue(new Error('详情加载失败'))
    const { wrapper, store } = await mountApp('/mail/core/1/INBOX/21')

    expect(wrapper.find('.mail-row').exists()).toBe(true)
    expect(wrapper.find('.error-detail').text()).toContain('详情加载失败')

    store.isLoading = true
    await nextTick()

    expect(wrapper.find('.error-detail').text()).toContain('详情加载失败')
    expect(store.error).toBeNull()
  })

  it('retries a failed cross-account folder with the route scope', async () => {
    const records = [item({ itemId: 31, accountId: 8, accountEmail: 'other@gmail.com' })]
    vi.mocked(apiClient.listWorkspaceMailItems)
      .mockRejectedValueOnce(new Error('归档加载失败'))
      .mockResolvedValue({ ...emptyPage, records, total: records.length })
    const { wrapper } = await mountApp('/mail/core/8/ARCHIVE')

    await flushPromises()
    await flushPromises()
    expect(wrapper.find('.error-state').text()).toContain('归档加载失败')
    await wrapper.find('.error-state button').trigger('click')
    await flushPromises()

    expect(apiClient.listWorkspaceMailItems).toHaveBeenLastCalledWith(
      'archive', undefined, undefined, 1, 20, 8
    )
    expect(wrapper.find('.error-state').exists()).toBe(false)
  })
})
