import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as apiClient from '../api/client'
import type { Label, Mail, MailItem, User } from '../types'
import type {
  AdvancedSearchParams,
  AgentHealthResponse,
  DailyBriefingResponse,
  DisconnectAccountResponse,
  ImapSmtpConnectPayload,
  ImapSmtpTestResponse,
  MailAccount,
  MailboxItem,
  MailDetail,
  MailSendResponse,
  NotificationPollResponse,
  ProviderDescriptor,
  ProvisionSmartMailPayload,
  SendMailPayload,
  SyncAccountResponse,
  ThreadMessage,
  UpdateUserSettingsPayload,
  UserSettings,
  WorkspaceMailDetail,
  WorkspaceView
} from '../types/mail'

export const STANDARD_FOLDER_IDS = ['INBOX', 'STARRED', 'SENT', 'DRAFTS', 'ARCHIVE', 'TRASH', 'JUNK']
export const SMART_VIEW_IDS = ['VIEW_TODAY', 'VIEW_IMPORTANT', 'VIEW_UNREAD', 'VIEW_JUNK']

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
  const accounts = ref<MailAccount[]>([])
  const accountsLoaded = ref(false)
  const providerDescriptors = ref<ProviderDescriptor[]>([])
  const activeAccountId = ref<number | null>(null)
  const mailDomain = ref('smartmail.local')
  const selfProvisionEnabled = ref(true)

  const currentLabel = ref<string>('INBOX')

  const labels = ref<Label[]>([
    { id: 'INBOX', name: '收件箱', count: 0, color: '#1f2937' },
    { id: 'STARRED', name: '标星', count: 0, color: '#f59e0b' },
    { id: 'SENT', name: '已发送', count: 0, color: '#10b981' },
    { id: 'DRAFTS', name: '草稿', count: 0, color: '#8b5cf6' },
    { id: 'ARCHIVE', name: '归档', count: 0, color: '#0ea5e9' },
    { id: 'TRASH', name: '垃圾箱', count: 0, color: '#ef4444' },
    { id: 'JUNK', name: '垃圾邮件', count: 0, color: '#6b7280' }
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
  const advancedFilters = ref<AdvancedSearchParams>({})
  const unreadCount = ref(0)

  // ============ 计算属性 ============
  const aiEnabled = computed(() => userSettings.value.aiEnabled)
  const activeAccounts = computed(() => accounts.value.filter(a => a.status === 'ACTIVE'))
  const defaultAccount = computed(
    () => activeAccounts.value.find(a => a.isDefault) || activeAccounts.value[0] || null
  )
  const externalAccounts = computed(() =>
    accounts.value.filter(a => a.providerType !== 'SMARTMAIL' && a.status !== 'DISCONNECTED')
  )
  const accountIssues = computed(() =>
    accounts.value.filter(a => a.status === 'AUTH_EXPIRED' || a.status === 'ERROR' || a.syncStatus === 'ERROR')
  )
  const syncingExternal = ref(false)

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

  const hasActiveFilters = computed(() => {
    const f = advancedFilters.value
    return Boolean(
      searchQuery.value.trim() ||
      f.sender?.trim() ||
      f.folder ||
      f.categoryId !== undefined ||
      f.accountId !== undefined ||
      f.read !== undefined ||
      f.dateFrom ||
      f.dateTo
    )
  })

  // ============ 内部辅助 ============
  const syncUserSettings = async () => {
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
      if (profile.mailDomain) {
        mailDomain.value = profile.mailDomain
      }
      if (profile.selfProvisionEnabled !== undefined) {
        selfProvisionEnabled.value = profile.selfProvisionEnabled
      }
      localStorage.setItem('smartmail_user', JSON.stringify(user.value))
    } catch {
      // ignore if called immediately after login failure
    }
  }

  const loadAccounts = async (): Promise<void> => {
    let fetcher: typeof apiClient.getMailAccounts | undefined
    try {
      fetcher = apiClient.getMailAccounts
    } catch {
      accountsLoaded.value = true
      return
    }
    if (typeof fetcher !== 'function') {
      accountsLoaded.value = true
      return
    }
    try {
      const list = await fetcher()
      accounts.value = list
      if (activeAccountId.value !== null && !list.some(a => a.id === activeAccountId.value)) {
        activeAccountId.value = null
      }
      accountsLoaded.value = true
    } catch {
      // keep existing accounts on transient network errors
    }
  }

  const loadProviderDescriptors = async (): Promise<void> => {
    let fetcher: typeof apiClient.getProviderDescriptors | undefined
    try {
      fetcher = apiClient.getProviderDescriptors
    } catch {
      return
    }
    if (typeof fetcher !== 'function') return
    try {
      const list = await fetcher()
      providerDescriptors.value = list
      const sm = list.find(d => d.providerType === 'SMARTMAIL')
      if (sm?.domain) {
        mailDomain.value = sm.domain
      }
    } catch {
      // ignore descriptor fetch errors
    }
  }

  const refreshWorkspaceViews = async (): Promise<void> => {
    if (!aiEnabled.value) return
    try {
      const res = activeAccountId.value !== null
        ? await apiClient.getWorkspaceViews(activeAccountId.value)
        : await apiClient.getWorkspaceViews()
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
      const archiveFolder = (res.folders || []).find(f => f.key === 'archive')
      const archiveLabel = labels.value.find(l => l.id === 'ARCHIVE')
      if (archiveFolder && archiveLabel) {
        archiveLabel.count = archiveFolder.count ?? 0
      }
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
        loadAccounts(),
        loadProviderDescriptors(),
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
        loadAccounts(),
        loadProviderDescriptors(),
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
    if (callServer && localStorage.getItem('smartmail_token')) {
      void apiClient.logoutServer()
    }
    localStorage.removeItem('smartmail_token')
    localStorage.removeItem('smartmail_user')
    user.value = null
    accounts.value = []
    accountsLoaded.value = false
    providerDescriptors.value = []
    activeAccountId.value = null
    mailboxItems.value = []
    selectedItemIds.value = []
    mailDetailCache.value.clear()
    workspaceDetailCache.value.clear()
    mailThreadCache.value.clear()
    dailyBriefing.value = null
    currentLabel.value = 'INBOX'
    searchQuery.value = ''
    advancedFilters.value = {}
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
      if (profile.mailDomain) {
        mailDomain.value = profile.mailDomain
      }
      if (profile.selfProvisionEnabled !== undefined) {
        selfProvisionEnabled.value = profile.selfProvisionEnabled
      }
      localStorage.setItem('smartmail_user', JSON.stringify(user.value))
      await Promise.all([
        loadAccounts(),
        loadProviderDescriptors(),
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
    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    try {
      let result: apiClient.PageResponse<MailboxItem>
      if (aiEnabled.value) {
        const accountFilter = activeAccountId.value
        if (labelOrView in SMART_VIEW_MAP) {
          result = accountFilter !== null
            ? await apiClient.listWorkspaceMailItems(
              SMART_VIEW_MAP[labelOrView], undefined, undefined, requestedPage, requestedPageSize, accountFilter
            )
            : await apiClient.listWorkspaceMailItems(
              SMART_VIEW_MAP[labelOrView], undefined, undefined, requestedPage, requestedPageSize
            )
        } else if (/^\d+$/.test(labelOrView)) {
          result = accountFilter !== null
            ? await apiClient.listWorkspaceMailItems(
              'all', Number(labelOrView), undefined, requestedPage, requestedPageSize, accountFilter
            )
            : await apiClient.listWorkspaceMailItems(
              'all', Number(labelOrView), undefined, requestedPage, requestedPageSize
            )
        } else {
          result = accountFilter !== null
            ? await apiClient.listWorkspaceMailItems(
              labelOrView.toLowerCase(), undefined, undefined, requestedPage, requestedPageSize, accountFilter
            )
            : await apiClient.listWorkspaceMailItems(
              labelOrView.toLowerCase(), undefined, undefined, requestedPage, requestedPageSize
            )
        }
      } else {
        const target = labelOrView in SMART_VIEW_MAP ? 'INBOX' : labelOrView
        result = await apiClient.listMailbox(target, requestedPage, requestedPageSize)
        labelOrView = target
      }

      mailboxItems.value = result.records
      total.value = result.total
      pageSize.value = result.pageSize
      page.value = result.page
      currentLabel.value = labelOrView
    } catch (err) {
      error.value = err instanceof Error ? err.message : '加载邮箱失败'
      if (propagateError) {
        throw err
      }
    } finally {
      isLoading.value = false
    }
  }

  const loadStarredMails = async (requestedPage: number = 1): Promise<void> => {
    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    try {
      const result = aiEnabled.value
        ? (activeAccountId.value !== null
          ? await apiClient.listWorkspaceMailItems('starred', undefined, undefined, requestedPage, pageSize.value, activeAccountId.value)
          : await apiClient.listWorkspaceMailItems('starred', undefined, undefined, requestedPage, pageSize.value))
        : await apiClient.searchMailbox({ starred: true, accountId: activeAccountId.value ?? undefined, page: requestedPage, pageSize: pageSize.value })
      mailboxItems.value = result.records
      total.value = result.total
      page.value = result.page
      pageSize.value = result.pageSize
      currentLabel.value = 'STARRED'
    } catch (err) {
      error.value = err instanceof Error ? err.message : '加载星标邮件失败'
    } finally {
      isLoading.value = false
    }
  }

  const searchMailbox = async (
    keywordOrParams: string | AdvancedSearchParams,
    requestedPage: number = 1
  ): Promise<void> => {
    const params: AdvancedSearchParams = typeof keywordOrParams === 'string'
      ? { ...advancedFilters.value, keyword: keywordOrParams.trim() }
      : { ...keywordOrParams }
    searchQuery.value = (params.keyword || '').trim()
    advancedFilters.value = {
      sender: params.sender,
      folder: params.folder,
      categoryId: params.categoryId,
      accountId: params.accountId,
      read: params.read,
      dateFrom: params.dateFrom,
      dateTo: params.dateTo
    }

    if (!hasActiveFilters.value) {
      if (currentLabel.value === 'STARRED') {
        await loadStarredMails(requestedPage)
      } else {
        await loadMailbox(currentLabel.value, requestedPage, pageSize.value)
      }
      return
    }

    isLoading.value = true
    error.value = null
    selectedItemIds.value = []
    try {
      const fallbackFolder = !params.folder && STANDARD_FOLDER_IDS.includes(currentLabel.value) && currentLabel.value !== 'STARRED'
        ? currentLabel.value
        : params.folder
      const fallbackCategoryId = params.categoryId ?? (/^\d+$/.test(currentLabel.value) ? Number(currentLabel.value) : undefined)
      const fallbackStarred = params.starred ?? (currentLabel.value === 'STARRED' ? true : undefined)

      const result = await apiClient.searchMailbox({
        keyword: searchQuery.value,
        folder: fallbackFolder,
        categoryId: fallbackCategoryId,
        starred: fallbackStarred,
        sender: params.sender,
        read: params.read,
        dateFrom: params.dateFrom,
        dateTo: params.dateTo,
        accountId: params.accountId ?? (activeAccountId.value ?? undefined),
        page: requestedPage,
        pageSize: pageSize.value
      })
      mailboxItems.value = result.records
      total.value = result.total
      page.value = result.page
    } catch (err) {
      error.value = err instanceof Error ? err.message : '搜索邮件失败'
      throw err
    } finally {
      isLoading.value = false
    }
  }

  const clearSearch = async (): Promise<void> => {
    searchQuery.value = ''
    advancedFilters.value = {}
    await selectLabel(currentLabel.value)
  }

  const refreshCurrent = async (): Promise<void> => {
    if (hasActiveFilters.value) {
      await searchMailbox({ ...advancedFilters.value, keyword: searchQuery.value }, page.value)
    } else if (currentLabel.value === 'STARRED') {
      await loadStarredMails(page.value)
    } else {
      await loadMailbox(currentLabel.value, page.value, pageSize.value)
    }
    void refreshWorkspaceViews()
  }

  // ============ 详情与线程 ============
  const getMailDetailByItem = async (itemId: number, force: boolean = false): Promise<MailDetail | null> => {
    if (!force) {
      const cached = mailDetailCache.value.get(itemId)
      if (cached) return cached
    }
    isLoading.value = true
    error.value = null
    try {
      const detail = await apiClient.getMailDetailByItem(itemId)
      mailDetailCache.value.set(itemId, detail)
      return detail
    } catch (err) {
      error.value = err instanceof Error ? err.message : '获取邮件详情失败'
      return null
    } finally {
      isLoading.value = false
    }
  }

  const getWorkspaceDetail = async (itemId: number, force: boolean = false): Promise<WorkspaceMailDetail | null> => {
    if (!force) {
      const cached = workspaceDetailCache.value.get(itemId)
      if (cached) return cached
    }
    try {
      const detail = await apiClient.getWorkspaceMailItemDetail(itemId)
      workspaceDetailCache.value.set(itemId, detail)
      return detail
    } catch {
      return null
    }
  }

  const getMailDetail = async (mailId: number): Promise<MailDetail | null> => {
    const matched = mailboxItems.value.find(m => m.mailId === mailId)
    if (matched) {
      return getMailDetailByItem(matched.itemId)
    }
    try {
      return await apiClient.getMailDetail(mailId)
    } catch (err) {
      error.value = err instanceof Error ? err.message : '获取邮件详情失败'
      return null
    }
  }

  const getMailThread = async (mailId: number, force: boolean = false): Promise<ThreadMessage[]> => {
    const cached = mailThreadCache.value.get(mailId)
    if (cached && !force) return cached
    try {
      let thread: ThreadMessage[] = []
      try {
        thread = await apiClient.getMailThread(mailId)
      } catch {
        const current = await apiClient.getMailDetail(mailId)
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
      mailThreadCache.value.set(mailId, thread)
      return thread
    } catch {
      return []
    }
  }

  const getMailPath = async (mailId: number, force: boolean = false): Promise<ThreadMessage[]> => {
    const cached = mailThreadCache.value.get(mailId)
    if (cached && !force) return cached
    try {
      const path = await apiClient.getMailPath(mailId)
      path.sort((a, b) => new Date(a.sentAt).getTime() - new Date(b.sentAt).getTime())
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
      await refreshCurrent()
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
  const addLabel = async (labelName: string, color: string = '#4f46e5'): Promise<void> => {
    const category = await apiClient.createCategory(labelName, color)
    labels.value.push({
      id: category.id.toString(),
      name: category.name,
      count: 0,
      color: category.color
    })
  }

  const editLabel = async (labelId: string, name: string, color: string): Promise<void> => {
    const categoryId = parseInt(labelId, 10)
    if (isNaN(categoryId)) return
    const updated = await apiClient.updateCategory(categoryId, { name, color })
    const target = labels.value.find(l => l.id === labelId)
    if (target) {
      target.name = updated.name
      target.color = updated.color
    }
    await refreshCurrent()
  }

  const deleteLabel = async (labelId: string): Promise<void> => {
    const categoryId = parseInt(labelId, 10)
    if (!isNaN(categoryId)) {
      await apiClient.deleteCategory(categoryId)
    }
    const index = labels.value.findIndex(l => l.id === labelId)
    if (index > -1) {
      labels.value.splice(index, 1)
    }
    if (currentLabel.value === labelId) {
      await selectLabel('INBOX')
    }
  }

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
      if (label.id !== 'DRAFTS') {
        label.count = notification.unreadByLabel[label.id] ?? 0
      }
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
    const draft = labels.value.find(label => label.id === 'DRAFTS')
    if (!draft) return
    const key = `smartmail_draft_${user.value?.id || 'anonymous'}`
    const raw = localStorage.getItem(key)
    if (!raw) {
      draft.count = 0
      return
    }
    try {
      const value = JSON.parse(raw) as Record<string, unknown>
      const hasText = ['to', 'cc', 'bcc', 'subject', 'content']
        .some(field => typeof value[field] === 'string' && value[field].trim().length > 0)
      const hasAttachments = Array.isArray(value.attachments) && value.attachments.length > 0
      draft.count = hasText || hasAttachments ? 1 : 0
    } catch {
      localStorage.removeItem(key)
      draft.count = 0
    }
  }

  const selectLabel = async (label: string): Promise<void> => {
    searchQuery.value = ''
    advancedFilters.value = {}
    currentLabel.value = label
    if (label === 'STARRED') {
      await loadStarredMails()
    } else {
      await loadMailbox(label)
    }
  }

  const updateSettings = async (patch: UpdateUserSettingsPayload): Promise<UserSettings> => {
    const updated = await apiClient.updateUserSettings(patch)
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
      const res = activeAccountId.value !== null
        ? await apiClient.getDailyBriefing(activeAccountId.value)
        : await apiClient.getDailyBriefing()
      dailyBriefing.value = res
      return res
    } finally {
      briefingLoading.value = false
    }
  }

  const archiveItem = async (itemId: number): Promise<void> => {
    await moveMail(itemId, 'ARCHIVE')
  }

  const batchArchive = async (): Promise<void> => {
    await batchMove('ARCHIVE')
  }

  const syncAllExternalAccounts = async (): Promise<number> => {
    const targets = activeAccounts.value.filter(a =>
      a.providerType !== 'SMARTMAIL' && (activeAccountId.value === null || a.id === activeAccountId.value)
    )
    if (!targets.length) {
      await refreshCurrent()
      return 0
    }
    syncingExternal.value = true
    let totalFetched = 0
    try {
      for (const acc of targets) {
        const res = await apiClient.syncMailAccount(acc.id)
        totalFetched += res.fetchedCount || 0
      }
      await loadAccounts()
      await refreshCurrent()
      void refreshUnreadCounts()
      return totalFetched
    } finally {
      syncingExternal.value = false
    }
  }

  const selectAccount = async (accountId: number | null): Promise<void> => {
    activeAccountId.value = accountId
    await refreshCurrent()
    void loadAccounts()
  }

  const provisionSmartMailAccount = async (payload: ProvisionSmartMailPayload): Promise<MailAccount> => {
    const created = await apiClient.provisionSmartMailAccount(payload)
    await loadAccounts()
    await refreshCurrent()
    return created
  }

  const setDefaultAccount = async (accountId: number): Promise<void> => {
    await apiClient.setDefaultMailAccount(accountId)
    await loadAccounts()
  }

  const disconnectAccount = async (
    accountId: number,
    purgeData: boolean = false
  ): Promise<DisconnectAccountResponse> => {
    const res = await apiClient.disconnectMailAccount(accountId, purgeData)
    if (purgeData && activeAccountId.value === accountId) {
      activeAccountId.value = null
    }
    mailDetailCache.value.clear()
    workspaceDetailCache.value.clear()
    await loadAccounts()
    await refreshCurrent()
    void refreshUnreadCounts()
    return res
  }

  const syncAccount = async (accountId: number): Promise<SyncAccountResponse> => {
    const res = await apiClient.syncMailAccount(accountId)
    await loadAccounts()
    await refreshCurrent()
    void refreshUnreadCounts()
    return res
  }

  const testImapSmtpConnection = async (payload: ImapSmtpConnectPayload): Promise<ImapSmtpTestResponse> => {
    return apiClient.testImapSmtpConnection(payload)
  }

  const connectImapSmtpAccount = async (payload: ImapSmtpConnectPayload): Promise<MailAccount> => {
    const connected = await apiClient.connectImapSmtpAccount(payload)
    await loadAccounts()
    await refreshCurrent()
    void refreshUnreadCounts()
    return connected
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
    accounts,
    accountsLoaded,
    providerDescriptors,
    activeAccountId,
    activeAccounts,
    externalAccounts,
    accountIssues,
    syncingExternal,
    defaultAccount,
    mailDomain,
    selfProvisionEnabled,
    currentLabel,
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
    advancedFilters,
    hasActiveFilters,
    unreadCount,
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
    getWorkspaceDetail,
    getMailThread,
    getMailPath,
    sendMail,
    sendMessage,
    searchMailbox,
    clearSearch,
    refreshCurrent,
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
    archiveItem,
    batchArchive,
    changeCategory,
    changeItemCategory,
    removeItemCategory,
    selectLabel,
    addLabel,
    editLabel,
    deleteLabel,
    initializeCategories,
    updateSettings,
    dailyBriefing,
    briefingLoading,
    generateDailyBriefing,
    updateUsername,
    loadAccounts,
    loadProviderDescriptors,
    selectAccount,
    provisionSmartMailAccount,
    setDefaultAccount,
    disconnectAccount,
    syncAccount,
    syncAllExternalAccounts,
    testImapSmtpConnection,
    connectImapSmtpAccount,
    getMailById,
    markAsRead,
    toggleStar,
    moveToLabel
  }
})
