import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import DailyBriefingCard from '../components/DailyBriefingCard.vue'
import MailApp from '../pages/MailApp.vue'
import { LAST_WORKSPACE_KEY, useNotificationCenterStore } from '../stores/notificationCenter'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, MailDetail, MailboxItem, MailboxTreeAccount, MailboxTreeFolder } from '../types/mail'

vi.mock('../api/client', () => ({
  listMailAccounts: vi.fn(),
  getMailboxTree: vi.fn(),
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

const standardFolders = (): MailboxTreeFolder[] => [
  { key: 'INBOX', label: '收件箱', kind: 'standard', count: 1, unreadCount: 1 },
  { key: 'DRAFTS', label: '草稿', kind: 'standard', count: 0, unreadCount: 0 },
  { key: 'SENT', label: '已发送', kind: 'standard', count: 0, unreadCount: 0 },
  { key: 'TRASH', label: '已删除', kind: 'standard', count: 0, unreadCount: 0 },
  { key: 'JUNK', label: '垃圾邮件', kind: 'standard', count: 0, unreadCount: 0 },
  { key: 'ARCHIVE', label: '存档', kind: 'standard', count: 0, unreadCount: 0 }
]

const treeAccounts: MailboxTreeAccount[] = [
  {
    accountId: 1,
    email: 'writer@qq.com',
    provider: 'IMAP',
    displayName: 'QQ 邮箱',
    connected: true,
    status: 'ACTIVE',
    unreadCount: 1,
    folders: [
      ...standardFolders(),
      { key: 'QQ邮件订阅', label: 'QQ邮件订阅', kind: 'other', count: 2, unreadCount: 1 }
    ]
  },
  {
    accountId: 8,
    email: 'other@gmail.com',
    provider: 'GMAIL',
    displayName: 'Gmail',
    connected: true,
    status: 'ACTIVE',
    unreadCount: 0,
    folders: standardFolders()
  }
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
      { path: '/mail/notifications', component: { template: '<div />' }, meta: { space: 'notifications' } },
      { path: '/mail/approvals', component: MailApp, meta: { space: 'approvals' } }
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
  it.each(['connected', 'failed'] as const)('opens accounts and consumes the Gmail %s result once', async result => {
    const { wrapper, router } = await mountApp(`/mail/core/1/INBOX?gmail=${result}&source=fixture`, { withUser: true })

    const accountsDialog = wrapper.getComponent({ name: 'MailAccountsDialog' })
    expect(accountsDialog.props('modelValue')).toBe(true)
    expect(accountsDialog.props('gmailResult')).toBe(result)
    expect(router.currentRoute.value.query).toEqual({ source: 'fixture' })

    accountsDialog.vm.$emit('update:modelValue', false)
    await flushPromises()
    expect(accountsDialog.props('gmailResult')).toBeNull()
    wrapper.unmount()
  })

  beforeEach(() => {
    vi.clearAllMocks()
    storage.clear()
    sessionStorage.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => storage.set(key, value),
      removeItem: (key: string) => storage.delete(key),
      clear: () => storage.clear()
    })
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue(accounts)
    vi.mocked(apiClient.getMailboxTree).mockResolvedValue({ accounts: treeAccounts })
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

  it('keeps a non-standard folder key from the tree route and loads it by folder', async () => {
    const { router, store } = await mountApp('/mail/core/1/QQ邮件订阅')

    expect(router.currentRoute.value.params.folder).toBe('QQ邮件订阅')
    expect(store.currentLabel).toBe('QQ邮件订阅')
    expect(apiClient.searchMailbox).toHaveBeenLastCalledWith({
      accountId: 1,
      folder: 'QQ邮件订阅',
      page: 1,
      pageSize: 20
    })
  })

  it('switches account and folder scopes from the tree and updates the URL', async () => {
    const { wrapper, router } = await mountApp('/mail/core/8/SENT')

    const writerAccount = wrapper
      .findAll('button.account-select')
      .find(button => button.text().includes('writer@qq.com'))!
    await writerAccount.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/mail/core/1/INBOX')

    const otherFolder = wrapper
      .findAll('button.folder-row')
      .find(button => button.text().includes('QQ邮件订阅'))!
    await otherFolder.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.params).toMatchObject({
      accountId: '1',
      folder: 'QQ邮件订阅'
    })
  })

  it('shows the mailbox tree unread counts from the tree endpoint', async () => {
    const { wrapper } = await mountApp('/mail/core/1/INBOX')

    expect(wrapper.find('.account-unread').text()).toBe('1')
    expect(wrapper.findAll('.unread-count').some(node => node.text() === '1')).toBe(true)
  })

  it('opens the notification drawer from the deep link and returns to the last workspace', async () => {
    sessionStorage.setItem(LAST_WORKSPACE_KEY, '/mail/agent-mail')
    const { wrapper, router } = await mountApp('/mail/notifications')
    await flushPromises()

    const center = useNotificationCenterStore()
    expect(center.isOpen).toBe(true)
    expect(wrapper.find('.notifications-drawer').exists()).toBe(true)
    expect(router.currentRoute.value.fullPath).toBe('/mail/agent-mail')

    await wrapper.get('button[aria-label="关闭通知"]').trigger('click')
    await flushPromises()

    expect(center.isOpen).toBe(false)
    expect(router.currentRoute.value.fullPath).toBe('/mail/agent-mail')
  })

  it('falls back to Core when the deep link has no recorded workspace', async () => {
    const { router } = await mountApp('/mail/notifications')
    await flushPromises()

    expect(router.currentRoute.value.path.startsWith('/mail/core')).toBe(true)
    expect(useNotificationCenterStore().isOpen).toBe(true)
  })

  it('opens the approvals page from its own rail entry', async () => {
    vi.mocked(apiClient.listSendApprovals).mockResolvedValue({
      records: [], total: 0, page: 1, pageSize: 20
    })
    const { wrapper, router } = await mountApp('/mail/approvals', { withUser: true })
    await flushPromises()

    expect(router.currentRoute.value.fullPath).toBe('/mail/approvals')
    expect(wrapper.text()).toContain('发信审批')
    expect(wrapper.find('.rail-item.active[aria-label="发信审批"]').exists()).toBe(true)
    expect(wrapper.find('.approvals-page').exists()).toBe(true)
  })
})
