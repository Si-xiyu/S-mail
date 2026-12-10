import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, MailboxItem } from '../types/mail'

vi.mock('../api/client', () => ({
  login: vi.fn(),
  register: vi.fn(),
  logoutServer: vi.fn(),
  getCurrentUser: vi.fn(),
  updateUserProfile: vi.fn(),
  updateUserSettings: vi.fn(),
  listMailbox: vi.fn(),
  listWorkspaceMailItems: vi.fn(),
  getWorkspaceViews: vi.fn(),
  getWorkspaceMailItemDetail: vi.fn(),
  getMailDetail: vi.fn(),
  getMailDetailByItem: vi.fn(),
  searchMailbox: vi.fn(),
  sendMail: vi.fn(),
  deleteMail: vi.fn(),
  markMailRead: vi.fn(),
  starMail: vi.fn(),
  moveMail: vi.fn(),
  batchMarkRead: vi.fn(),
  batchStar: vi.fn(),
  batchDelete: vi.fn(),
  batchMove: vi.fn(),
  listCategories: vi.fn(),
  pollNotifications: vi.fn(),
  getAgentHealth: vi.fn(),
  listMailAccounts: vi.fn(),
  getMailboxTree: vi.fn()
}))

function sampleItem(itemId: number, mailId: number, starred = false): MailboxItem {
  return {
    itemId,
    mailId,
    senderEmail: 'teacher@smartmail.local',
    subject: `Mail ${itemId}`,
    preview: 'Preview',
    folder: 'INBOX',
    read: false,
    starred,
    priority: 'NORMAL',
    hasAttachment: false,
    receivedAt: '2026-12-06T10:00:00'
  }
}

describe('useMailStore', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    vi.mocked(apiClient.pollNotifications).mockResolvedValue({
      unreadCount: 0,
      newMailCount: 0,
      inboxCount: 1,
      junkCount: 0,
      unreadByLabel: {},
      cursor: '2026-12-06T10:00:00'
    })
    vi.mocked(apiClient.getWorkspaceViews).mockResolvedValue({
      views: [],
      folders: [],
      categories: []
    })
  })

  it('deleteMail in STARRED view calls loadStarredMails instead of folder=STARRED', async () => {
    const store = useMailStore()
    store.currentLabel = 'STARRED'
    vi.mocked(apiClient.deleteMail).mockResolvedValue(undefined)
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [sampleItem(22, 100, true)],
      total: 1,
      page: 1,
      pageSize: 20
    })

    await store.deleteMail('22')

    expect(apiClient.deleteMail).toHaveBeenCalledWith(22)
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('starred', undefined, undefined, 1, 20)
  })

  it('selectLabel clears the keyword search state', async () => {
    const store = useMailStore()
    store.searchQuery = 'old query'
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.selectLabel('SENT')

    expect(store.searchQuery).toBe('')
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('sent', undefined, undefined, 1, 20)
  })

  it('uses the workspace endpoint for archive and drafts when AI is enabled', async () => {
    const store = useMailStore()
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.selectMailboxScope(7, 'ARCHIVE')
    expect(apiClient.listWorkspaceMailItems).toHaveBeenLastCalledWith(
      'archive', undefined, undefined, 1, 20, 7
    )

    await store.selectMailboxScope(7, 'DRAFTS')
    expect(apiClient.listWorkspaceMailItems).toHaveBeenLastCalledWith(
      'drafts', undefined, undefined, 1, 20, 7
    )
  })

  it('uses the basic mailbox endpoint for unscoped folders when AI is disabled', async () => {
    const store = useMailStore()
    store.userSettings.aiEnabled = false
    vi.mocked(apiClient.listMailbox).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.selectLabel('ARCHIVE')

    expect(apiClient.listMailbox).toHaveBeenCalledWith('ARCHIVE', 1, 20)
  })

  it('switches to basic mode mailbox endpoint when aiEnabled is turned off', async () => {
    const store = useMailStore()
    store.currentLabel = 'VIEW_TODAY'
    vi.mocked(apiClient.updateUserSettings).mockResolvedValue({
      aiEnabled: false,
      agentAutoWriteEnabled: false
    })
    vi.mocked(apiClient.listMailbox).mockResolvedValue({
      records: [sampleItem(1, 10)],
      total: 1,
      page: 1,
      pageSize: 20
    })

    await store.updateSettings({ aiEnabled: false })

    expect(store.aiEnabled).toBe(false)
    expect(store.currentLabel).toBe('INBOX')
    expect(apiClient.listMailbox).toHaveBeenCalledWith('INBOX', 1, 20)
  })

  it('keeps an inbox account filter across search and pagination regardless of AI mode', async () => {
    const store = useMailStore()
    const result = { records: [], total: 0, page: 1, pageSize: 20 }
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue(result)
    vi.mocked(apiClient.searchMailbox).mockResolvedValue(result)

    await store.selectInboxAccount(7)
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('inbox', undefined, undefined, 1, 20, 7)

    await store.searchMailbox('project', 2)
    expect(apiClient.searchMailbox).toHaveBeenLastCalledWith(expect.objectContaining({
      accountId: 7, folder: 'INBOX', keyword: 'project', page: 2
    }))

    store.userSettings.aiEnabled = false
    await store.clearSearch()
    expect(apiClient.searchMailbox).toHaveBeenLastCalledWith({
      accountId: 7, folder: 'INBOX', page: 1, pageSize: 20
    })

    await store.selectLabel('SENT')
    expect(apiClient.listMailbox).toHaveBeenCalledWith('SENT', 1, 20)
  })

  it('forwards the inbox account scope to detail reads when the item is not in the list', async () => {
    const store = useMailStore()
    store.currentLabel = 'INBOX'
    store.inboxAccountId = 7
    vi.mocked(apiClient.getMailDetailByItem).mockResolvedValue({} as never)

    await store.getMailDetailByItem(99, true)

    expect(apiClient.getMailDetailByItem).toHaveBeenCalledWith(99, 7)
  })

  it('loads any folder under an explicit account scope', async () => {
    const store = useMailStore()
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [sampleItem(30, 300)],
      total: 1,
      page: 1,
      pageSize: 20
    })

    await store.selectMailboxScope(7, 'SENT')

    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith(
      'sent', undefined, undefined, 1, 20, 7
    )
    expect(store.currentAccountId).toBe(7)
    expect(store.currentLabel).toBe('SENT')
    expect(store.mailboxItems.map(item => item.itemId)).toEqual([30])
  })

  it('uses basic search with account and folder when AI is disabled in the shell', async () => {
    const store = useMailStore()
    store.userSettings.aiEnabled = false
    vi.mocked(apiClient.searchMailbox).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.selectMailboxScope(7, 'ARCHIVE')

    expect(apiClient.searchMailbox).toHaveBeenCalledWith({
      accountId: 7,
      folder: 'ARCHIVE',
      page: 1,
      pageSize: 20
    })
  })

  it('loads a non-standard folder by its raw key instead of a workspace view', async () => {
    const store = useMailStore()
    vi.mocked(apiClient.searchMailbox).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.selectMailboxScope(7, 'QQ邮件订阅')

    expect(apiClient.searchMailbox).toHaveBeenCalledWith({
      accountId: 7,
      folder: 'QQ邮件订阅',
      page: 1,
      pageSize: 20
    })
    expect(apiClient.listWorkspaceMailItems).not.toHaveBeenCalled()
  })

  it('loads the account tree and keeps the API unread counts untouched', async () => {
    const store = useMailStore()
    vi.mocked(apiClient.getMailboxTree).mockResolvedValue({
      accounts: [{
        accountId: 7,
        email: 'writer@qq.com',
        provider: 'IMAP',
        displayName: 'QQ 邮箱',
        connected: true,
        status: 'ACTIVE',
        unreadCount: 3,
        folders: [
          { key: 'INBOX', label: '收件箱', kind: 'standard', count: 5, unreadCount: 2 },
          { key: 'JUNK', label: '垃圾邮件', kind: 'standard', count: 2, unreadCount: 1 }
        ]
      }]
    })

    await store.loadMailboxTree()

    expect(store.mailboxTree).toHaveLength(1)
    expect(store.mailboxTree[0].unreadCount).toBe(3)
    expect(store.mailboxTree[0].folders.map(folder => [folder.key, folder.unreadCount])).toEqual([
      ['INBOX', 2],
      ['JUNK', 1]
    ])
    expect(store.mailboxTreeLoaded).toBe(true)
  })

  it('keeps the explicit account scope when refreshing the current list', async () => {
    const store = useMailStore()
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [],
      total: 0,
      page: 2,
      pageSize: 20
    })
    store.currentAccountId = 7
    store.currentLabel = 'TRASH'
    store.page = 2
    store.pageSize = 20

    await store.refreshCurrent()

    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith(
      'trash', undefined, undefined, 2, 20, 7
    )
  })

  it('returns the accepted provider submission even if refreshing search results fails', async () => {
    const store = useMailStore()
    store.searchQuery = 'project'
    const payload = { accountId: 7, to: ['user@example.test'], subject: 'Project', contentText: 'Body' }
    const submitted = {
      mailId: 10, messageNo: 'sent', delivery: { delivered: [], failed: [], submitted: payload.to }
    }
    vi.mocked(apiClient.sendMail).mockResolvedValue(submitted)
    vi.mocked(apiClient.searchMailbox).mockRejectedValue(new Error('refresh failure'))

    await expect(store.sendMessage(payload)).resolves.toEqual(submitted)
    expect(store.error).toBe('refresh failure')
  })

  it('ignores a stale account refresh that resolves after a newer one', async () => {
    const store = useMailStore()
    store.user = { id: '7', email: 'owner@smartmail.local', name: 'Owner' }
    store.inboxAccountId = 9
    let resolveOld!: (value: MailAccount[]) => void
    let resolveNew!: (value: MailAccount[]) => void
    vi.mocked(apiClient.listMailAccounts)
      .mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve }))
      .mockReturnValueOnce(new Promise(resolve => { resolveNew = resolve }))

    const oldRequest = store.reloadMailAccounts()
    const newRequest = store.reloadMailAccounts()

    resolveNew([{ id: 9, provider: 'QQ', email: 'new@qq.com', connected: true, lastSyncedAt: null, syncError: null }])
    await newRequest
    resolveOld([{ id: 8, provider: 'GMAIL', email: 'old@gmail.com', connected: true, lastSyncedAt: null, syncError: null }])
    await oldRequest

    expect(store.mailAccounts.map(account => account.email)).toEqual(['new@qq.com'])
    expect(store.inboxAccountId).toBe(9)
  })

  it('keeps only the latest mailbox response when the user switches views', async () => {
    const store = useMailStore()
    let resolveInbox!: (value: { records: MailboxItem[]; total: number; page: number; pageSize: number }) => void
    let resolveSent!: (value: { records: MailboxItem[]; total: number; page: number; pageSize: number }) => void
    vi.mocked(apiClient.listWorkspaceMailItems)
      .mockReturnValueOnce(new Promise(resolve => { resolveInbox = resolve }))
      .mockReturnValueOnce(new Promise(resolve => { resolveSent = resolve }))

    const inboxRequest = store.loadMailbox('INBOX', 1, 20)
    const sentRequest = store.loadMailbox('SENT', 2, 20)

    resolveSent({ records: [sampleItem(30, 300)], total: 21, page: 2, pageSize: 20 })
    await sentRequest
    resolveInbox({ records: [sampleItem(20, 200)], total: 20, page: 1, pageSize: 20 })
    await inboxRequest

    expect(store.currentLabel).toBe('SENT')
    expect(store.page).toBe(2)
    expect(store.mailboxItems.map(item => item.itemId)).toEqual([30])
    expect(store.isLoading).toBe(false)
  })

  it('clears user-scoped state and discards late detail responses on logout', async () => {
    const storage = new Map<string, string>()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => storage.set(key, value),
      removeItem: (key: string) => storage.delete(key)
    })
    const store = useMailStore()
    store.userSettings.aiEnabled = false
    store.unreadCount = 5
    store.labels.push({ id: '99', name: 'Private', count: 3, color: '#000' })
    const detail = {
      itemId: 21,
      mailId: 101,
      messageNo: 'm',
      senderEmail: 'a@b.c',
      subject: 'Late',
      contentText: 'secret',
      contentHtml: null,
      folder: 'INBOX',
      read: true,
      starred: false,
      priority: 'NORMAL',
      sentAt: '2026-12-07T08:00:00',
      recipients: [],
      attachments: [],
      aiResults: []
    }
    let resolveDetail!: (value: typeof detail) => void
    vi.mocked(apiClient.getMailDetailByItem).mockReturnValue(new Promise(resolve => { resolveDetail = resolve }))
    const pending = store.getMailDetailByItem(21, true)

    store.logout(false)
    resolveDetail(detail)
    await pending

    expect(store.userSettings.aiEnabled).toBe(true)
    expect(store.unreadCount).toBe(0)
    expect(store.labels.some(label => label.id === '99')).toBe(false)
    expect(store.mailDetailCache.size).toBe(0)
    vi.unstubAllGlobals()
  })

  it('batchMarkRead forwards selected itemIds and clears selection', async () => {
    const store = useMailStore()
    store.toggleSelectItem(11)
    store.toggleSelectItem(12)
    vi.mocked(apiClient.batchMarkRead).mockResolvedValue(undefined)
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.batchMarkRead(true)

    expect(apiClient.batchMarkRead).toHaveBeenCalledWith([11, 12], true)
    expect(store.selectedItemIds).toEqual([])
  })

  it('does not pollute list error state when markMailRead or starMail fails', async () => {
    const store = useMailStore()
    store.mailboxItems = [sampleItem(21, 101, false)]
    store.error = null
    vi.mocked(apiClient.markMailRead).mockRejectedValue(new Error('邮箱账号已断开'))
    vi.mocked(apiClient.starMail).mockRejectedValue(new Error('邮箱账号已断开'))

    await expect(store.markMailRead(21, true)).rejects.toThrow('邮箱账号已断开')
    expect(store.error).toBeNull()
    expect(store.mailboxItems[0].read).toBe(false)

    await expect(store.starMail(21, true)).rejects.toThrow('邮箱账号已断开')
    expect(store.error).toBeNull()
    expect(store.mailboxItems[0].starred).toBe(false)
  })
})
