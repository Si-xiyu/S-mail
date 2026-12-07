import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import { useMailStore } from '../stores/mailStore'
import type { MailboxItem } from '../types/mail'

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
  getAgentHealth: vi.fn()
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

  it('selectLabel clears active searchQuery and advancedFilters', async () => {
    const store = useMailStore()
    store.searchQuery = 'old query'
    store.advancedFilters = { sender: 'someone@smartmail.local' }
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [],
      total: 0,
      page: 1,
      pageSize: 20
    })

    await store.selectLabel('SENT')

    expect(store.searchQuery).toBe('')
    expect(store.advancedFilters).toEqual({})
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('sent', undefined, undefined, 1, 20)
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
})
