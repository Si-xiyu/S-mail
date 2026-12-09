import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as apiClient from '../api/client'
import { useMailboxAdminStore } from './mailboxAdminStore'
import type { Label, Mail, MailItem, User } from '../types'
import type {
  AgentHealthResponse,
  DailyBriefingResponse,
  MailAccount,
  MailboxItem,
  MailboxTreeAccount,
  MailDetail,
  MailSendResponse,
  NotificationPollResponse,
  SendMailPayload,
  ThreadMessage,
  UpdateUserSettingsPayload,
  UserSettings,
  WorkspaceMailDetail,
  WorkspaceView
} from '../types/mail'

export const STANDARD_FOLDER_IDS = ['INBOX', 'STARRED', 'SENT', 'DRAFTS', 'ARCHIVE', 'TRASH', 'JUNK']
export const SMART_VIEW_IDS = ['VIEW_TODAY', 'VIEW_IMPORTANT', 'VIEW_UNREAD', 'VIEW_JUNK']

/** 工作台视图接口支持的标准文件夹；其余（其他文件夹）走 mailbox/search 的 folder 参数。 */
const WORKSPACE_VIEW_FOLDERS = new Set(['INBOX', 'SENT', 'DRAFTS', 'TRASH', 'JUNK', 'ARCHIVE'])

const SMART_VIEW_MAP: Record<string, string> = {
  VIEW_TODAY: 'today',
  VIEW_IMPORTANT: 'important',
  VIEW_UNREAD: 'unread',
  VIEW_JUNK: 'junk'
}

export const useMailStore = defineStore('mail', () => {
  // ============ 状态 ============
  const user = ref<User | null>(null)
  const userSettings = ref<UserSettings>({
    aiEnabled: true,
    agentAutoWriteEnabled: false,
    preSendCheckEnabled: true
  })
  const agentHealth = ref<AgentHealthResponse | null>(null)
  const dailyBriefing = ref<DailyBriefingResponse | null>(null)
  const briefingLoading = ref(false)

  const currentLabel = ref<string>('INBOX')
  const currentAccountId = ref<number>()
  const mailAccounts = ref<MailAccount[]>([])
  const inboxAccountId = ref<number>()
  const connectedMailAccounts = computed(() => mailAccounts.value.filter(account => account.connected))

  /** Core 左栏的账号级邮箱树，未读数以接口返回为准。 */
  const mailboxTree = ref<MailboxTreeAccount[]>([])
  const mailboxTreeLoading = ref(false)
  const mailboxTreeError = ref<string | null>(null)
  const mailboxTreeLoaded = ref(false)


  const labels = ref<Label[]>([
    { id: 'INBOX', name: '收件箱', count: 0 },
    { id: 'STARRED', name: '标星', count: 0 },
    { id: 'SENT', name: '已发送', count: 0 },
    { id: 'DRAFTS', name: '邮箱草稿', count: 0 },
    { id: 'ARCHIVE', name: '归档', count: 0 },
    { id: 'TRASH', name: '垃圾箱', count: 0 },
    { id: 'JUNK', name: '垃圾邮件', count: 0 }
  ])

  const workspaceViews = ref<WorkspaceView[]>([
    { key: 'today', label: '今日邮件', count: 0 },
    { key: 'important', label: '重要优先', count: 0 },
    { key: 'unread', label: '未读待办', count: 0 },
    { key: 'junk', label: 'AI 垃圾过滤', count: 0 }
  ])

  const mailboxItems = ref<MailboxItem[]>([])
  const selectedItemIds = ref<number[]>([])
  const mailDetailCache = ref<Map<number, MailDetail>>(new Map())
  const workspaceDetailCache = ref<Map<number, WorkspaceMailDetail>>(new Map())
  const mailThreadCache = ref<Map<number, ThreadMessage[]>>(new Map())

  const isLoading = ref(false)
  const error = ref<string | null>(null)
  const total = ref(0)
  const page = ref(1)
  const pageSize = ref(20)
  const searchQuery = ref('')
  const unreadCount = ref(0)
  const localDraftCount = ref(0)
  let listRequestSeq = 0
  let accountsRequestSeq = 0
  let treeRequestSeq = 0
  let sessionVersion = 0

  // ============ 计算属性 ============
  const aiEnabled = computed(() => userSettings.value.aiEnabled)

  const currentMailItems = computed((): MailboxItem[] => {
    return mailboxItems.value
  })

  const mailItems = computed((): MailItem[] => {
    return currentMailItems.value.map(item => ({
      id: item.itemId.toString(),
      subject: item.subject,
      senderName: '',
      senderEmail: item.senderEmail,
      preview: item.summaryPreview || item.preview,
      timestamp: new Date(item.receivedAt).getTime(),
      read: item.read,
      starred: item.starred,
      labels: [item.folder],
      hasAttachment: item.hasAttachment
    } as MailItem))
  })

  // ============ 内部辅助 ============
  const syncUserSettings = async () => {
    const version = sessionVersion
    try {
      const profile = await apiClient.getCurrentUser()
      if (version !== sessionVersion) return
      user.value = {
        id: profile.id.toString(),
        email: profile.email,
        name: profile.username
      }
      if (profile.settings) {
        userSettings.value = { ...profile.settings }
      }
      localStorage.setItem('smartmail_user', JSON.stringify(user.value))
    } catch {
      // ignore if called immediately after login failure
    }
  }

  const refreshWorkspaceViews = async (): Promise<void> => {
    if (!aiEnabled.value) return
    try {
      const res = await apiClient.getWorkspaceViews()
      const viewNameMap: Record<string, string> = {
        today: '今日邮件',
        important: '重要优先',
        unread: '未读待办',
        junk: 'AI 垃圾过滤'
      }
      workspaceViews.value = res.views.map(v => ({
        ...v,
        label: viewNameMap[v.key] || v.label
      }))
    } catch (err) {
      console.error('Failed to load workspace views:', err)
    }
  }

  const refreshAgentHealth = async (): Promise<void> => {
    try {
      agentHealth.value = await apiClient.getAgentHealth()
    } catch {
      agentHealth.value = null
    }
  }

  // ============ 认证 ============
  const login = async (email: string, password: string): Promise<void> => {
    sessionVersion += 1
    isLoading.value = true
    error.value = null
    try {
      const userProfile = await apiClient.login(email, password)
      user.value = {
        id: userProfile.id.toString(),
        email: userProfile.email,
        name: userProfile.username
      }
      localStorage.setItem('smartmail_user', JSON.stringify(user.value))
      await syncUserSettings()
      await Promise.all([
        loadMailbox('INBOX'),
        initializeCategories(),
        refreshWorkspaceViews(),
        refreshUnreadCounts()
      ])
    } catch (err) {
      error.value = err instanceof Error ? err.message : '登录失败'
      throw err
    } finally {
      isLoading.value = false
    }
  }

  const register = async (email: string, username: string, password: string): Promise<void> => {
    sessionVersion += 1
    isLoading.value = true
    error.value = null
    try {
      const userProfile = await apiClient.register(email, username, password)
      user.value = {
        id: userProfile.id.toString(),
        email: userProfile.email,
        name: userProfile.username
      }
      localStorage.setItem('smartmail_user', JSON.stringify(user.value))
      await syncUserSettings()
      await Promise.all([
        loadMailbox('INBOX'),
        initializeCategories(),
        refreshWorkspaceViews(),
        refreshUnreadCounts()
      ])
    } catch (err) {
      error.value = err instanceof Error ? err.message : '注册失败'
      throw err
    } finally {
      isLoading.value = false
    }
  }

  const logout = (callServer: boolean = false): void => {
    sessionVersion += 1
    listRequestSeq += 1
    accountsRequestSeq += 1
    treeRequestSeq += 1
    if (callServer && localStorage.getItem('smartmail_token')) {
      void apiClient.logoutServer()
    }
    localStorage.removeItem('smartmail_token')
    localStorage.removeItem('smartmail_user')
    try {
      useMailboxAdminStore().reset()
    } catch {
      // Logout must still clear local mail state if the admin store is unavailable.
    }
    user.value = null
    mailboxItems.value = []
    selectedItemIds.value = []
    mailDetailCache.value.clear()
    workspaceDetailCache.value.clear()
    mailThreadCache.value.clear()
    dailyBriefing.value = null
    currentLabel.value = 'INBOX'
    currentAccountId.value = undefined
    mailAccounts.value = []
    mailboxTree.value = []
    mailboxTreeLoading.value = false
    mailboxTreeError.value = null
    mailboxTreeLoaded.value = false
    inboxAccountId.value = undefined
    localDraftCount.value = 0
    searchQuery.value = ''
    total.value = 0
    page.value = 1
    unreadCount.value = 0
    isLoading.value = false
    briefingLoading.value = false
    agentHealth.value = null
    userSettings.value = {
      aiEnabled: true,
      agentAutoWriteEnabled: false,
      preSendCheckEnabled: true
    }
    labels.value = labels.value
      .filter(label => STANDARD_FOLDER_IDS.includes(label.id))
      .map(label => ({ ...label, count: 0 }))
    workspaceViews.value = [
      { key: 'today', label: '今日邮件', count: 0 },
      { key: 'important', label: '重要优先', count: 0 },
      { key: 'unread', label: '未读待办', count: 0 },
      { key: 'junk', label: 'AI 垃圾过滤', count: 0 }
    ]
    error.value = null
  }

  const initializeUser = async (): Promise<boolean> => {
    const token = localStorage.getItem('smartmail_token')
    if (!token) {
      user.value = null
      return false
    }

    try {
      const profile = await apiClient.getCurrentUser()
      user.value = {
        id: profile.id.toString(),
        email: profile.email,
        name: profile.username
      }
      if (profile.settings) {
        userSettings.value = { ...profile.settings }
      }
      localStorage.setItem('smartmail_user', JSON.stringify(user.value))
      await Promise.all([
        loadMailbox('INBOX', 1, 20, true),
        initializeCategories(),
        refreshWorkspaceViews(),
        refreshUnreadCounts()
      ])
      return true
    } catch (err) {
      console.error('Failed to restore authenticated session:', err)
      if (err instanceof apiClient.ApiError && err.status === 401) {
        logout(false)
        return false
      }

      const cachedUser = localStorage.getItem('smartmail_user')
      if (cachedUser) {
        try {
          user.value = JSON.parse(cachedUser)
          error.value = '暂时无法连接服务器，请稍后刷新重试'
          return true
        } catch {
          user.value = null
        }
      }
      return false
    }
  }

  // ============ 邮箱加载与搜索 ============
  const loadMailbox = async (
    labelOrView: string = 'INBOX',
    requestedPage: number = 1,
    requestedPageSize: number = 20,
    propagateError: boolean = false
  ): Promise<void> => {
    const requestId = ++listRequestSeq
    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    try {
      let result: apiClient.PageResponse<MailboxItem>
      if (labelOrView === 'INBOX' && inboxAccountId.value !== undefined) {
        result = aiEnabled.value
          ? await apiClient.listWorkspaceMailItems('inbox', undefined, undefined, requestedPage, requestedPageSize, inboxAccountId.value)
          : await apiClient.searchMailbox({
            folder: 'INBOX', accountId: inboxAccountId.value, page: requestedPage, pageSize: requestedPageSize
          })
      } else if (aiEnabled.value) {
        if (labelOrView in SMART_VIEW_MAP) {
          result = await apiClient.listWorkspaceMailItems(
            SMART_VIEW_MAP[labelOrView], undefined, undefined, requestedPage, requestedPageSize
          )
        } else if (/^\d+$/.test(labelOrView)) {
          result = await apiClient.listWorkspaceMailItems(
            'all', Number(labelOrView), undefined, requestedPage, requestedPageSize
          )
        } else {
          result = await apiClient.listWorkspaceMailItems(
            labelOrView.toLowerCase(), undefined, undefined, requestedPage, requestedPageSize
          )
        }
      } else {
        const target = labelOrView in SMART_VIEW_MAP ? 'INBOX' : labelOrView
        result = await apiClient.listMailbox(target, requestedPage, requestedPageSize)
        labelOrView = target
      }

      if (requestId !== listRequestSeq) return
      mailboxItems.value = result.records
      total.value = result.total
      pageSize.value = result.pageSize
      page.value = result.page
      currentLabel.value = labelOrView
    } catch (err) {
      if (requestId !== listRequestSeq) return
      error.value = err instanceof Error ? err.message : '加载邮箱失败'
      if (propagateError) {
        throw err
      }
    } finally {
      if (requestId === listRequestSeq) isLoading.value = false
    }
  }

  /**
   * 以账号 + 文件夹为范围加载列表。URL 是唯一范围来源，旧的无账号
   * loadMailbox 仍保留给既有调用方，两者共享同一份列表状态。
   */
  const loadScopedMailbox = async (
    accountId: number,
    folder: string,
    requestedPage: number = 1,
    requestedPageSize: number = pageSize.value
  ): Promise<void> => {
    const requestId = ++listRequestSeq
    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    currentAccountId.value = accountId
    try {
      let result: apiClient.PageResponse<MailboxItem>
      if (folder === 'STARRED') {
        result = aiEnabled.value
          ? await apiClient.listWorkspaceMailItems('starred', undefined, undefined, requestedPage, requestedPageSize, accountId)
          : await apiClient.searchMailbox({ accountId, starred: true, page: requestedPage, pageSize: requestedPageSize })
      } else if (aiEnabled.value && WORKSPACE_VIEW_FOLDERS.has(folder)) {
        result = await apiClient.listWorkspaceMailItems(
          folder.toLowerCase(), undefined, undefined, requestedPage, requestedPageSize, accountId
        )
      } else {
        result = await apiClient.searchMailbox({
          accountId,
          ...(/^\d+$/.test(folder) ? { categoryId: Number(folder) } : { folder }),
          page: requestedPage,
          pageSize: requestedPageSize
        })
      }

      if (requestId !== listRequestSeq) return
      mailboxItems.value = result.records
      total.value = result.total
      pageSize.value = result.pageSize
      page.value = result.page
      currentLabel.value = folder
    } catch (err) {
      if (requestId !== listRequestSeq) return
      error.value = err instanceof Error ? err.message : '加载邮箱失败'
      throw err
    } finally {
      if (requestId === listRequestSeq) isLoading.value = false
    }
  }

  const selectMailboxScope = async (
    accountId: number,
    folder: string,
    requestedPage: number = 1
  ): Promise<void> => {
    searchQuery.value = ''
    await loadScopedMailbox(accountId, folder, requestedPage)
  }

  const loadStarredMails = async (requestedPage: number = 1): Promise<void> => {
    const requestId = ++listRequestSeq
    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    try {
      const result = aiEnabled.value
        ? await apiClient.listWorkspaceMailItems('starred', undefined, undefined, requestedPage, pageSize.value)
        : await apiClient.searchMailbox({ starred: true, page: requestedPage, pageSize: pageSize.value })
      if (requestId !== listRequestSeq) return
      mailboxItems.value = result.records
      total.value = result.total
      page.value = result.page
      pageSize.value = result.pageSize
      currentLabel.value = 'STARRED'
    } catch (err) {
      if (requestId !== listRequestSeq) return
      error.value = err instanceof Error ? err.message : '加载星标邮件失败'
    } finally {
      if (requestId === listRequestSeq) isLoading.value = false
    }
  }

  const searchMailbox = async (
    keyword: string,
    requestedPage: number = 1
  ): Promise<void> => {
    searchQuery.value = keyword.trim()
    if (!searchQuery.value) {
      await refreshToPage(requestedPage)
      return
    }

    const requestId = ++listRequestSeq
    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    try {
      const folder = currentLabel.value === 'STARRED'
        || SMART_VIEW_IDS.includes(currentLabel.value)
        || /^\d+$/.test(currentLabel.value)
        ? undefined
        : currentLabel.value
      const categoryId = /^\d+$/.test(currentLabel.value) ? Number(currentLabel.value) : undefined
      const accountId = currentAccountId.value ?? (currentLabel.value === 'INBOX' ? inboxAccountId.value : undefined)
      const result = await apiClient.searchMailbox({
        ...(accountId !== undefined ? { accountId } : {}),
        keyword: searchQuery.value,
        folder,
        categoryId,
        starred: currentLabel.value === 'STARRED' ? true : undefined,
        page: requestedPage,
        pageSize: pageSize.value
      })
      if (requestId !== listRequestSeq) return
      mailboxItems.value = result.records
      total.value = result.total
      page.value = result.page
    } catch (err) {
      if (requestId !== listRequestSeq) return
      error.value = err instanceof Error ? err.message : '搜索邮件失败'
      throw err
    } finally {
      if (requestId === listRequestSeq) isLoading.value = false
    }
  }

  const reloadMailAccounts = async (): Promise<void> => {
    const userId = user.value?.id
    if (userId === undefined) return
    const requestId = ++accountsRequestSeq
    const accounts = await apiClient.listMailAccounts()
    if (requestId !== accountsRequestSeq) return
    if (user.value?.id === userId) {
      mailAccounts.value = accounts
      if (!accounts.some(account => account.id === inboxAccountId.value)) inboxAccountId.value = undefined
      if (!accounts.some(account => account.id === currentAccountId.value)) currentAccountId.value = undefined
    }
  }

  /**
   * 读取 Core 左栏的账号级邮箱树。
   * silent 用于列表刷新后的计数同步：失败时保留旧树，不打断当前界面。
   */
  const loadMailboxTree = async (silent: boolean = false): Promise<void> => {
    const requestId = ++treeRequestSeq
    if (!silent) {
      mailboxTreeLoading.value = true
      mailboxTreeError.value = null
    }
    try {
      const response = await apiClient.getMailboxTree()
      if (requestId !== treeRequestSeq) return
      mailboxTree.value = response.accounts
      mailboxTreeError.value = null
      mailboxTreeLoaded.value = true
    } catch (err) {
      if (requestId !== treeRequestSeq) return
      if (silent) return
      mailboxTreeError.value = err instanceof Error ? err.message : '加载邮箱树失败'
      mailboxTreeLoaded.value = true
      throw err
    } finally {
      if (requestId === treeRequestSeq && !silent) mailboxTreeLoading.value = false
    }
  }

  const refreshMailboxTree = async (): Promise<void> => {
    await loadMailboxTree(true)
  }

  const selectInboxAccount = async (accountId: number | undefined): Promise<void> => {
    inboxAccountId.value = accountId
    currentAccountId.value = accountId
    await loadMailbox('INBOX')
  }

  const clearSearch = async (): Promise<void> => {
    searchQuery.value = ''
    if (currentAccountId.value !== undefined) {
      await loadScopedMailbox(currentAccountId.value, currentLabel.value, 1)
      return
    }
    await selectLabel(currentLabel.value)
  }

  const clearMailCaches = (): void => {
    mailDetailCache.value.clear()
    workspaceDetailCache.value.clear()
    mailThreadCache.value.clear()
  }

  const clearMailboxView = (): void => {
    listRequestSeq += 1
    isLoading.value = false
    error.value = null
    mailboxItems.value = []
    selectedItemIds.value = []
    total.value = 0
    page.value = 1
    currentAccountId.value = undefined
    currentLabel.value = 'INBOX'
    searchQuery.value = ''
  }

  const refreshToPage = async (requestedPage: number): Promise<void> => {
    if (currentAccountId.value !== undefined) {
      await loadScopedMailbox(currentAccountId.value, currentLabel.value, requestedPage, pageSize.value)
    } else if (currentLabel.value === 'STARRED') {
      await loadStarredMails(requestedPage)
    } else {
      await loadMailbox(currentLabel.value, requestedPage, pageSize.value)
    }
  }

  const refreshCurrent = async (): Promise<void> => {
    if (searchQuery.value) {
      await searchMailbox(searchQuery.value, page.value)
    } else {
      await refreshToPage(page.value)
    }
    void refreshWorkspaceViews()
    if (mailboxTreeLoaded.value) void refreshMailboxTree()
  }

  // ============ 详情与线程 ============
  const getMailDetailByItem = async (
    itemId: number,
    force: boolean = false,
    accountId?: number
  ): Promise<MailDetail | null> => {
    if (!force) {
      const cached = mailDetailCache.value.get(itemId)
      if (cached) return cached
    }
    const version = sessionVersion
    try {
      const item = mailboxItems.value.find(m => m.itemId === itemId)
      const scopedAccountId = accountId
        ?? item?.accountId
        ?? (currentAccountId.value ?? (currentLabel.value === 'INBOX' ? inboxAccountId.value : undefined))
      const detail = await apiClient.getMailDetailByItem(itemId, scopedAccountId)
      if (version !== sessionVersion) return null
      mailDetailCache.value.set(itemId, detail)
      return detail
    } catch (err) {
      if (version !== sessionVersion) return null
      throw err
    }
  }

  /**
   * 解析一封邮件所属的邮箱账号。用于简报、全局助手等只携带 itemId
   * 的入口；查询失败或账号不在当前账号列表时返回 null。
   */
  const resolveMailAccount = async (
    itemId: number
  ): Promise<{ accountId: number; folder: string } | null> => {
    const item = mailboxItems.value.find(candidate => candidate.itemId === itemId)
    const cached = mailDetailCache.value.get(itemId) ?? workspaceDetailCache.value.get(itemId)
    const localAccountId = item?.accountId ?? cached?.accountId
    if (typeof localAccountId === 'number') {
      return { accountId: localAccountId, folder: item?.folder ?? cached?.folder ?? 'INBOX' }
    }

    try {
      const detail = await apiClient.getMailDetailByItem(itemId)
      if (typeof detail.accountId !== 'number') return null
      if (!mailAccounts.value.some(account => account.id === detail.accountId)) return null
      return { accountId: detail.accountId, folder: detail.folder || 'INBOX' }
    } catch {
      return null
    }
  }

  const getWorkspaceDetail = async (
    itemId: number,
    force: boolean = false,
    accountId?: number
  ): Promise<WorkspaceMailDetail | null> => {
    if (!force) {
      const cached = workspaceDetailCache.value.get(itemId)
      if (cached) return cached
    }
    const version = sessionVersion
    try {
      const item = mailboxItems.value.find(m => m.itemId === itemId)
      const scopedAccountId = accountId
        ?? item?.accountId
        ?? (currentAccountId.value ?? (currentLabel.value === 'INBOX' ? inboxAccountId.value : undefined))
      const detail = await apiClient.getWorkspaceMailItemDetail(itemId, scopedAccountId)
      if (version !== sessionVersion) return null
      workspaceDetailCache.value.set(itemId, detail)
      return detail
    } catch {
      return null
    }
  }

  const getMailDetail = async (mailId: number): Promise<MailDetail | null> => {
    const matched = mailboxItems.value.find(m => m.mailId === mailId)
    if (matched) {
      return getMailDetailByItem(matched.itemId, false, matched.accountId ?? undefined)
    }
    try {
      return await apiClient.getMailDetail(mailId)
    } catch (err) {
      error.value = err instanceof Error ? err.message : '获取邮件详情失败'
      return null
    }
  }

  const getMailThread = async (
    mailId: number,
    force: boolean = false,
    accountId?: number
  ): Promise<ThreadMessage[]> => {
    const cached = mailThreadCache.value.get(mailId)
    if (cached && !force) return cached
    const version = sessionVersion
    try {
      let thread: ThreadMessage[] = []
      try {
        const matched = mailboxItems.value.find(m => m.mailId === mailId || m.itemId === mailId)
        const scopedAccountId = accountId
          ?? matched?.accountId
          ?? (currentAccountId.value ?? (currentLabel.value === 'INBOX' ? inboxAccountId.value : undefined))
        thread = await apiClient.getMailThread(mailId, scopedAccountId)
      } catch {
        const matched = mailboxItems.value.find(m => m.mailId === mailId || m.itemId === mailId)
        const scopedAccountId = accountId
          ?? matched?.accountId
          ?? (currentAccountId.value ?? (currentLabel.value === 'INBOX' ? inboxAccountId.value : undefined))
        const current = await apiClient.getMailDetail(mailId, scopedAccountId)
        thread = [{
          mailId: current.mailId,
          senderEmail: current.senderEmail,
          subject: current.subject,
          contentText: current.contentText,
          sentAt: current.sentAt,
          parentMailId: null,
          threadId: null
        }]
      }
      thread.sort((a, b) => new Date(a.sentAt).getTime() - new Date(b.sentAt).getTime())
      if (version !== sessionVersion) return []
      mailThreadCache.value.set(mailId, thread)
      return thread
    } catch {
      return []
    }
  }

  const getMailPath = async (mailId: number, force: boolean = false): Promise<ThreadMessage[]> => {
    const cached = mailThreadCache.value.get(mailId)
    if (cached && !force) return cached
    const version = sessionVersion
    try {
      const matched = mailboxItems.value.find(m => m.mailId === mailId || m.itemId === mailId)
      const scopedAccountId = matched?.accountId
        ?? (currentAccountId.value ?? (currentLabel.value === 'INBOX' ? inboxAccountId.value : undefined))
      const path = await apiClient.getMailPath(mailId, scopedAccountId)
      path.sort((a, b) => new Date(a.sentAt).getTime() - new Date(b.sentAt).getTime())
      if (version !== sessionVersion) return []
      mailThreadCache.value.set(mailId, path)
      return path
    } catch {
      return []
    }
  }

  // ============ 写信与操作 ============
  const sendMessage = async (payload: SendMailPayload): Promise<MailSendResponse> => {
    isLoading.value = true
    error.value = null
    try {
      const result = await apiClient.sendMail(payload)
      mailThreadCache.value.clear()
      mailDetailCache.value.clear()
      workspaceDetailCache.value.clear()
      try {
        await refreshCurrent()
      } catch {
        // A refresh failure must not turn an accepted submission into a retry.
      }
      return result
    } catch (err) {
      error.value = err instanceof Error ? err.message : '发送邮件失败'
      throw err
    } finally {
      isLoading.value = false
    }
  }

  const sendMail = async (
    to: string[],
    subject: string,
    contentText: string,
    cc: string[] = [],
    contentHtml?: string,
    parentMailId?: number
  ): Promise<void> => {
    await sendMessage({ to, cc, subject, contentText, contentHtml, parentMailId })
  }

  const markMailRead = async (itemId: number, read: boolean): Promise<void> => {
    error.value = null
    try {
      await apiClient.markMailRead(itemId, read)
      const item = mailboxItems.value.find(m => m.itemId === itemId)
      if (item) item.read = read
      void refreshUnreadCounts()
      void refreshWorkspaceViews()
      if (mailboxTreeLoaded.value) void refreshMailboxTree()
    } catch (err) {
      error.value = err instanceof Error ? err.message : '更新邮件状态失败'
      throw err
    }
  }

  const starMail = async (itemId: number, starred: boolean): Promise<void> => {
    error.value = null
    try {
      await apiClient.starMail(itemId, starred)
      const item = mailboxItems.value.find(m => m.itemId === itemId)
      if (item) item.starred = starred
      void refreshUnreadCounts()
    } catch (err) {
      error.value = err instanceof Error ? err.message : '更新星标状态失败'
      throw err
    }
  }

  const deleteItem = async (itemId: number): Promise<void> => {
    error.value = null
    try {
      await apiClient.deleteMail(itemId)
      mailDetailCache.value.delete(itemId)
      workspaceDetailCache.value.delete(itemId)
      await refreshCurrent()
      void refreshUnreadCounts()
    } catch (err) {
      error.value = err instanceof Error ? err.message : '删除邮件失败'
      throw err
    }
  }

  const moveMail = async (itemId: number, folder: string): Promise<void> => {
    error.value = null
    try {
      await apiClient.moveMail(itemId, folder)
      mailDetailCache.value.delete(itemId)
      workspaceDetailCache.value.delete(itemId)
      await refreshCurrent()
      void refreshUnreadCounts()
    } catch (err) {
      error.value = err instanceof Error ? err.message : '移动邮件失败'
      throw err
    }
  }

  // ============ 批量操作 ============
  const toggleSelectItem = (itemId: number): void => {
    const idx = selectedItemIds.value.indexOf(itemId)
    if (idx >= 0) {
      selectedItemIds.value.splice(idx, 1)
    } else {
      selectedItemIds.value.push(itemId)
    }
  }

  const toggleSelectAll = (checked: boolean): void => {
    selectedItemIds.value = checked ? mailboxItems.value.map(i => i.itemId) : []
  }

  const batchMarkRead = async (read: boolean): Promise<void> => {
    if (!selectedItemIds.value.length) return
    await apiClient.batchMarkRead(selectedItemIds.value, read)
    selectedItemIds.value = []
    await refreshCurrent()
    void refreshUnreadCounts()
  }

  const batchStar = async (starred: boolean): Promise<void> => {
    if (!selectedItemIds.value.length) return
    await apiClient.batchStar(selectedItemIds.value, starred)
    selectedItemIds.value = []
    await refreshCurrent()
    void refreshUnreadCounts()
  }

  const batchDelete = async (): Promise<void> => {
    if (!selectedItemIds.value.length) return
    await apiClient.batchDelete(selectedItemIds.value)
    selectedItemIds.value = []
    await refreshCurrent()
    void refreshUnreadCounts()
  }

  const batchMove = async (folder: string): Promise<void> => {
    if (!selectedItemIds.value.length) return
    await apiClient.batchMove(selectedItemIds.value, folder)
    selectedItemIds.value = []
    await refreshCurrent()
    void refreshUnreadCounts()
  }

  // ============ 分类与标签 ============
  const changeItemCategory = async (itemId: number, categoryId: number): Promise<void> => {
    await apiClient.changeCategory(itemId, categoryId)
    mailDetailCache.value.delete(itemId)
    workspaceDetailCache.value.delete(itemId)
    await refreshCurrent()
    void refreshUnreadCounts()
  }

  const removeItemCategory = async (itemId: number, categoryId: number): Promise<void> => {
    await apiClient.removeItemCategory(itemId, categoryId)
    mailDetailCache.value.delete(itemId)
    workspaceDetailCache.value.delete(itemId)
    await refreshCurrent()
    void refreshUnreadCounts()
  }

  const initializeCategories = async (): Promise<void> => {
    try {
      const categories = await apiClient.listCategories()
      const customLabels = categories.map(cat => ({
        id: cat.id.toString(),
        name: cat.name,
        count: 0,
        color: cat.color
      }))
      const standardSet = new Set(STANDARD_FOLDER_IDS)
      labels.value = labels.value.filter(l => standardSet.has(l.id)).concat(customLabels)
    } catch (err) {
      console.error('Failed to load categories:', err)
    }
  }

  // ============ 计数、设置与切换 ============
  const applyNotificationCounts = (notification: NotificationPollResponse): void => {
    unreadCount.value = notification.unreadCount
    for (const label of labels.value) {
      label.count = notification.unreadByLabel[label.id] ?? 0
    }
  }

  const refreshUnreadCounts = async (): Promise<void> => {
    try {
      applyNotificationCounts(await apiClient.pollNotifications())
    } catch (err) {
      console.error('Failed to refresh unread counts:', err)
    }
  }

  const refreshDraftCount = (): void => {
    const key = `smartmail_draft_${user.value?.id || 'anonymous'}`
    const raw = localStorage.getItem(key)
    if (!raw) {
      localDraftCount.value = 0
      return
    }
    try {
      const value = JSON.parse(raw) as Record<string, unknown>
      const hasText = ['to', 'cc', 'bcc', 'subject', 'content']
        .some(field => typeof value[field] === 'string' && value[field].trim().length > 0)
      const hasAttachments = Array.isArray(value.attachments) && value.attachments.length > 0
      localDraftCount.value = hasText || hasAttachments ? 1 : 0
    } catch {
      localStorage.removeItem(key)
      localDraftCount.value = 0
    }
  }

  const selectLabel = async (label: string): Promise<void> => {
    searchQuery.value = ''
    currentAccountId.value = undefined
    currentLabel.value = label
    if (label === 'STARRED') {
      await loadStarredMails()
    } else {
      await loadMailbox(label)
    }
  }

  const updateSettings = async (patch: UpdateUserSettingsPayload): Promise<UserSettings> => {
    const version = sessionVersion
    const updated = await apiClient.updateUserSettings(patch)
    if (version !== sessionVersion) return updated
    const wasAi = userSettings.value.aiEnabled
    userSettings.value = updated
    if (!updated.aiEnabled && currentLabel.value in SMART_VIEW_MAP) {
      currentLabel.value = 'INBOX'
    }
    if (wasAi !== updated.aiEnabled) {
      workspaceDetailCache.value.clear()
      await refreshCurrent()
      if (updated.aiEnabled) {
        void refreshWorkspaceViews()
      }
    }
    void refreshAgentHealth()
    return updated
  }

  const generateDailyBriefing = async (): Promise<DailyBriefingResponse> => {
    briefingLoading.value = true
    try {
      const res = await apiClient.getDailyBriefing()
      dailyBriefing.value = res
      return res
    } finally {
      briefingLoading.value = false
    }
  }

  const updateUsername = async (username: string): Promise<void> => {
    const profile = await apiClient.updateUserProfile(username)
    user.value = {
      id: profile.id.toString(),
      email: profile.email,
      name: profile.username
    }
    localStorage.setItem('smartmail_user', JSON.stringify(user.value))
  }

  // ============ 向后兼容方法 ============
  const getMailById = (id: string): Mail | null => {
    const itemId = parseInt(id, 10)
    const item = mailboxItems.value.find(m => m.itemId === itemId || m.mailId === itemId)
    if (!item) return null
    return {
      id: item.itemId.toString(),
      itemId: item.itemId,
      subject: item.subject,
      senderName: '',
      senderEmail: item.senderEmail,
      to: [],
      content: item.preview,
      timestamp: new Date(item.receivedAt).getTime(),
      read: item.read,
      starred: item.starred,
      labels: [item.folder]
    }
  }

  const markAsRead = async (id: string): Promise<void> => {
    const parsed = parseInt(id, 10)
    const item = mailboxItems.value.find(m => m.itemId === parsed || m.mailId === parsed)
    if (item && !item.read) {
      await markMailRead(item.itemId, true)
    }
  }

  const toggleStar = async (id: string): Promise<void> => {
    const parsed = parseInt(id, 10)
    const item = mailboxItems.value.find(m => m.itemId === parsed || m.mailId === parsed)
    if (item) {
      await starMail(item.itemId, !item.starred)
    }
  }

  const deleteMailCompat = async (id: string): Promise<void> => {
    const parsed = parseInt(id, 10)
    const item = mailboxItems.value.find(m => m.itemId === parsed || m.mailId === parsed)
    await deleteItem(item ? item.itemId : parsed)
  }

  const moveToLabel = async (id: string, label: string): Promise<void> => {
    const parsed = parseInt(id, 10)
    const item = mailboxItems.value.find(m => m.itemId === parsed || m.mailId === parsed)
    if (item) {
      await moveMail(item.itemId, label)
    }
  }

  const changeCategory = async (id: string, categoryId: string): Promise<void> => {
    const parsed = parseInt(id, 10)
    const catId = parseInt(categoryId, 10)
    const item = mailboxItems.value.find(m => m.itemId === parsed || m.mailId === parsed)
    await changeItemCategory(item ? item.itemId : parsed, catId)
  }

  return {
    user,
    userSettings,
    aiEnabled,
    agentHealth,
    currentLabel,
    currentAccountId,
    mailAccounts,
    connectedMailAccounts,
    inboxAccountId,
    mailboxTree,
    mailboxTreeLoading,
    mailboxTreeError,
    mailboxTreeLoaded,
    loadMailboxTree,
    refreshMailboxTree,
    reloadMailAccounts,
    selectInboxAccount,
    selectMailboxScope,
    loadScopedMailbox,
    labels,
    workspaceViews,
    mailboxItems,
    selectedItemIds,
    mailDetailCache,
    workspaceDetailCache,
    mailThreadCache,
    isLoading,
    error,
    total,
    page,
    pageSize,
    searchQuery,
    unreadCount,
    localDraftCount,
    currentMailItems,
    mailItems,
    login,
    register,
    logout,
    initializeUser,
    loadMailbox,
    loadStarredMails,
    getMailDetail,
    getMailDetailByItem,
    resolveMailAccount,
    getWorkspaceDetail,
    getMailThread,
    getMailPath,
    sendMail,
    sendMessage,
    searchMailbox,
    clearSearch,
    refreshCurrent,
    refreshToPage,
    clearMailCaches,
    clearMailboxView,
    refreshWorkspaceViews,
    refreshAgentHealth,
    applyNotificationCounts,
    refreshUnreadCounts,
    refreshDraftCount,
    markMailRead,
    starMail,
    deleteItem,
    deleteMail: deleteMailCompat,
    moveMail,
    toggleSelectItem,
    toggleSelectAll,
    batchMarkRead,
    batchStar,
    batchDelete,
    batchMove,
    changeCategory,
    changeItemCategory,
    removeItemCategory,
    selectLabel,
    initializeCategories,
    updateSettings,
    dailyBriefing,
    briefingLoading,
    generateDailyBriefing,
    updateUsername,
    getMailById,
    markAsRead,
    toggleStar,
    moveToLabel
  }
})
