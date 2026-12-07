import type { AxiosError } from 'axios'
import { createAxiosInstance, HttpTransport, type ApiTransport } from './transport'
import type {
  AdvancedSearchParams,
  AgentActionExecuteResponse,
  AgentChatResponse,
  AgentHealthResponse,
  AgentTaskResponse,
  AiComposePayload,
  AiComposeResponse,
  AiRewritePayload,
  AiRewriteResponse,
  Category,
  DailyBriefingResponse,
  DisconnectAccountResponse,
  ImapSmtpConnectPayload,
  ImapSmtpTestResponse,
  MailAccount,
  MailAccountFolder,
  MailDetail,
  MailboxItem,
  MailSendResponse,
  NotificationPollResponse,
  PendingAttachment,
  PreSendCheckPayload,
  PreSendCheckResponse,
  ProviderDescriptor,
  ProvisionSmartMailPayload,
  ReanalyzeRecentResponse,
  SendMailPayload,
  SyncAccountResponse,
  TestLlmPayload,
  TestLlmResponse,
  ThreadMessage,
  UpdateUserSettingsPayload,
  UserProfile,
  UserSettings,
  WorkspaceMailDetail,
  WorkspaceViewResponse
} from '../types/mail'

export class ApiError extends Error {
  constructor(
    message: string,
    public readonly status?: number,
    public readonly code?: number
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

const http = createAxiosInstance()
export const transport: ApiTransport = new HttpTransport(http)

http.interceptors.request.use((config) => {
  const token = localStorage.getItem('smartmail_token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response) => response,
  (error: AxiosError) => {
    if (error.response?.status === 401) {
      localStorage.removeItem('smartmail_token')
      localStorage.removeItem('smartmail_user')
      window.dispatchEvent(new CustomEvent('smartmail:unauthorized'))
    }

    const errorData = error.response?.data as { code?: number; message?: string } | undefined
    if (errorData?.message) {
      throw new ApiError(errorData.message, error.response?.status, errorData.code)
    }

    if (!error.response) {
      throw new ApiError('无法连接到后端服务，请确认 SmartMail 后端已启动')
    }

    if (error.response.status >= 500) {
      throw new ApiError(
        `后端服务不可用或端口被其他程序占用（HTTP ${error.response.status}），请确认 SmartMail 后端已正常启动`,
        error.response.status
      )
    }

    throw new ApiError(error.message, error.response?.status)
  }
)

interface ApiResponse<T> {
  code: number
  message: string
  data: T
}

export interface PageResponse<T> {
  records: T[]
  total: number
  page: number
  pageSize: number
}

// ============ 认证 & 用户 API ============
export async function login(email: string, password: string): Promise<UserProfile> {
  const { data } = await http.post<ApiResponse<{ token: string; userId: number; email: string; username: string }>>('/auth/login', {
    email,
    password
  })
  if (data.code !== 0) {
    throw new Error(data.message || '登录失败')
  }
  localStorage.setItem('smartmail_token', data.data.token)
  return {
    id: data.data.userId,
    email: data.data.email,
    username: data.data.username
  }
}

export async function register(email: string, username: string, password: string): Promise<UserProfile> {
  const { data } = await http.post<ApiResponse<{ token: string; userId: number; email: string; username: string }>>('/auth/register', {
    email,
    username,
    password
  })
  if (data.code !== 0) {
    throw new Error(data.message || '注册失败')
  }
  localStorage.setItem('smartmail_token', data.data.token)
  return {
    id: data.data.userId,
    email: data.data.email,
    username: data.data.username
  }
}

export async function logoutServer(): Promise<void> {
  try {
    await http.post('/auth/logout')
  } catch {
    // 登出接口即使网络异常也允许本地清理状态
  }
}

export async function getCurrentUser(): Promise<UserProfile> {
  const { data } = await http.get<ApiResponse<UserProfile>>('/users/me')
  if (data.code !== 0) {
    throw new ApiError(data.message || '获取用户信息失败', undefined, data.code)
  }
  return data.data
}

export async function updateUserProfile(username: string): Promise<UserProfile> {
  const { data } = await http.patch<ApiResponse<UserProfile>>('/users/me', { username })
  if (data.code !== 0) {
    throw new Error(data.message || '更新资料失败')
  }
  return data.data
}

export async function changePassword(oldPassword: string, newPassword: string): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>('/users/me/password', { oldPassword, newPassword })
  if (data.code !== 0) {
    throw new Error(data.message || '修改密码失败')
  }
}

export async function updateUserSettings(payload: UpdateUserSettingsPayload): Promise<UserSettings> {
  const { data } = await http.patch<ApiResponse<UserSettings>>('/users/me/settings', payload)
  if (data.code !== 0) {
    throw new Error(data.message || '更新设置失败')
  }
  return data.data
}

export async function testLlmSettings(payload: TestLlmPayload): Promise<TestLlmResponse> {
  const { data } = await http.post<ApiResponse<TestLlmResponse>>('/users/me/settings/llm/test', payload, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message || '连接测试失败')
  }
  return data.data
}

export async function reanalyzeRecentMails(limit: number = 10, accountId?: number | null): Promise<ReanalyzeRecentResponse> {
  const { data } = await http.post<ApiResponse<ReanalyzeRecentResponse>>('/analysis/reanalyze-recent', null, {
    params: accountId ? { limit, accountId } : { limit }
  })
  if (data.code !== 0) {
    throw new Error(data.message || '提交重新分析失败')
  }
  return data.data
}

// ============ 邮箱账户 & Provider API ============
export async function getMailAccounts(): Promise<MailAccount[]> {
  const data = await transport.get<ApiResponse<MailAccount[]>>('/accounts')
  if (data.code !== 0) {
    throw new Error(data.message || '获取邮箱账户列表失败')
  }
  return data.data || []
}

export async function getProviderDescriptors(): Promise<ProviderDescriptor[]> {
  const data = await transport.get<ApiResponse<ProviderDescriptor[]>>('/accounts/providers')
  if (data.code !== 0) {
    throw new Error(data.message || '获取邮箱服务商信息失败')
  }
  return data.data || []
}

export async function provisionSmartMailAccount(payload: ProvisionSmartMailPayload): Promise<MailAccount> {
  const data = await transport.post<ApiResponse<MailAccount>>('/accounts/smartmail/provision', payload)
  if (data.code !== 0) {
    throw new Error(data.message || '开通自有邮箱失败')
  }
  return data.data
}

export async function setDefaultMailAccount(accountId: number): Promise<MailAccount> {
  const data = await transport.put<ApiResponse<MailAccount>>(`/accounts/${accountId}/default`)
  if (data.code !== 0) {
    throw new Error(data.message || '设置默认发件邮箱失败')
  }
  return data.data
}

export async function disconnectMailAccount(accountId: number, purgeData: boolean = false): Promise<DisconnectAccountResponse> {
  const data = await transport.delete<ApiResponse<DisconnectAccountResponse>>(`/accounts/${accountId}`, {
    params: { purgeData }
  })
  if (data.code !== 0) {
    throw new Error(data.message || '解绑邮箱失败')
  }
  return data.data
}

export async function syncMailAccount(accountId: number): Promise<SyncAccountResponse> {
  const data = await transport.post<ApiResponse<SyncAccountResponse>>(`/accounts/${accountId}/sync`)
  if (data.code !== 0) {
    throw new Error(data.message || '同步邮箱失败')
  }
  return data.data
}

export async function testImapSmtpConnection(payload: ImapSmtpConnectPayload): Promise<ImapSmtpTestResponse> {
  const data = await transport.post<ApiResponse<ImapSmtpTestResponse>>('/accounts/imap/test', payload, {
    timeout: 30000
  })
  if (data.code !== 0) {
    throw new Error(data.message || '测试连接失败')
  }
  return data.data
}

export async function connectImapSmtpAccount(payload: ImapSmtpConnectPayload): Promise<MailAccount> {
  const data = await transport.post<ApiResponse<MailAccount>>('/accounts/imap/connect', payload, {
    timeout: 45000
  })
  if (data.code !== 0) {
    throw new Error(data.message || '绑定邮箱失败')
  }
  return data.data
}

export async function getAccountFolders(accountId: number): Promise<MailAccountFolder[]> {
  const data = await transport.get<ApiResponse<MailAccountFolder[]>>(`/accounts/${accountId}/folders`)
  if (data.code !== 0) {
    throw new Error(data.message || '获取文件夹同步状态失败')
  }
  return data.data || []
}

// ============ 基础邮箱 & Workspace API ============
export async function listMailbox(
  folder: string = 'INBOX',
  page: number = 1,
  pageSize: number = 20
): Promise<PageResponse<MailboxItem>> {
  const data = await transport.get<ApiResponse<PageResponse<MailboxItem>>>('/mailbox', {
    params: { folder, page, pageSize }
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return {
    ...data.data,
    records: data.data.records || []
  }
}

export async function getWorkspaceViews(accountId?: number | null): Promise<WorkspaceViewResponse> {
  const data = await transport.get<ApiResponse<WorkspaceViewResponse>>('/workspace/views', {
    params: accountId ? { accountId } : undefined
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function listWorkspaceMailItems(
  view: string = 'inbox',
  categoryId?: number,
  keyword?: string,
  page: number = 1,
  pageSize: number = 20,
  accountId?: number | null
): Promise<PageResponse<MailboxItem>> {
  const data = await transport.get<ApiResponse<PageResponse<MailboxItem & { summaryPreview?: string }>>>('/workspace/mail-items', {
    params: {
      view,
      categoryId,
      keyword: keyword || undefined,
      accountId: accountId ?? undefined,
      page,
      pageSize
    }
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return {
    ...data.data,
    records: (data.data.records || []).map(item => ({
      ...item,
      preview: item.summaryPreview || item.preview || ''
    }))
  }
}

export async function getWorkspaceMailItemDetail(itemId: number): Promise<WorkspaceMailDetail> {
  const { data } = await http.get<ApiResponse<WorkspaceMailDetail>>(`/workspace/mail-items/${itemId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function getMailDetail(mailId: number): Promise<MailDetail> {
  const { data } = await http.get<ApiResponse<MailDetail>>(`/mails/${mailId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function getMailDetailByItem(itemId: number): Promise<MailDetail> {
  const { data } = await http.get<ApiResponse<MailDetail>>(`/mails/items/${itemId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function sendMail(payload: SendMailPayload): Promise<MailSendResponse> {
  const { data } = await http.post<ApiResponse<MailSendResponse>>('/mails/send', payload)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function markMailRead(itemId: number, read: boolean): Promise<void> {
  const { data } = await http.patch<ApiResponse<void>>(`/mailbox/items/${itemId}/read`, { read })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function starMail(itemId: number, starred: boolean): Promise<void> {
  const { data } = await http.patch<ApiResponse<void>>(`/mailbox/items/${itemId}/star`, { starred })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function deleteMail(itemId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>(`/mailbox/items/${itemId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function moveMail(itemId: number, folder: string): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>(`/mailbox/items/${itemId}/move`, { folder })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function batchMarkRead(itemIds: number[], read: boolean): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>('/mailbox/items/batch/read', { itemIds, read })
  if (data.code !== 0) throw new Error(data.message)
}

export async function batchStar(itemIds: number[], starred: boolean): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>('/mailbox/items/batch/star', { itemIds, starred })
  if (data.code !== 0) throw new Error(data.message)
}

export async function batchDelete(itemIds: number[]): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>('/mailbox/items/batch/delete', { itemIds })
  if (data.code !== 0) throw new Error(data.message)
}

export async function batchMove(itemIds: number[], folder: string): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>('/mailbox/items/batch/move', { itemIds, folder })
  if (data.code !== 0) throw new Error(data.message)
}

export async function getMailThread(mailId: number): Promise<ThreadMessage[]> {
  const { data } = await http.get<ApiResponse<ThreadMessage[]>>(`/mails/${mailId}/thread`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data || []
}

export async function getMailPath(mailId: number): Promise<ThreadMessage[]> {
  const { data } = await http.get<ApiResponse<ThreadMessage[]>>(`/mails/${mailId}/path`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data || []
}

export async function searchMailbox(
  paramsOrKeyword: string | AdvancedSearchParams,
  folder?: string,
  categoryId?: number,
  starred?: boolean,
  page: number = 1,
  pageSize: number = 20
): Promise<PageResponse<MailboxItem>> {
  const query: AdvancedSearchParams = typeof paramsOrKeyword === 'string'
    ? { keyword: paramsOrKeyword, folder, categoryId, starred, page, pageSize }
    : paramsOrKeyword

  const { data } = await http.get<ApiResponse<PageResponse<Omit<MailboxItem, 'preview'> & { snippet: string }>>>('/mailbox/search', {
    params: {
      keyword: query.keyword ?? '',
      folder: query.folder || undefined,
      categoryId: query.categoryId,
      starred: query.starred,
      sender: query.sender || undefined,
      read: query.read,
      dateFrom: query.dateFrom || undefined,
      dateTo: query.dateTo || undefined,
      accountId: query.accountId ?? undefined,
      page: query.page ?? 1,
      pageSize: query.pageSize ?? 20
    }
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return {
    ...data.data,
    records: (data.data.records || []).map(record => ({
      ...record,
      preview: record.snippet
    }))
  }
}

// ============ 附件 API ============
export async function uploadPendingAttachment(
  file: File,
  onProgress?: (percent: number) => void
): Promise<PendingAttachment> {
  const form = new FormData()
  form.append('file', file)
  const { data } = await http.post<ApiResponse<PendingAttachment>>('/compose/attachments', form, {
    onUploadProgress: (evt) => {
      if (onProgress && evt.total) {
        onProgress(Math.min(100, Math.round((evt.loaded * 100) / evt.total)))
      }
    }
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function removePendingAttachment(pendingAttachmentId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>(`/compose/attachments/${pendingAttachmentId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function downloadAttachment(attachmentId: number, fileName: string): Promise<void> {
  const response = await http.get<Blob>(`/attachments/${attachmentId}/download`, { responseType: 'blob' })
  const url = URL.createObjectURL(response.data)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  link.click()
  URL.revokeObjectURL(url)
}

export async function pollNotifications(since?: string): Promise<NotificationPollResponse> {
  const { data } = await http.get<ApiResponse<NotificationPollResponse>>('/notifications/poll', {
    params: { since }
  })
  if (data.code !== 0) {
    throw new Error(data.message || '同步邮箱失败')
  }
  return data.data
}

// ============ 分类 API ============
export async function listCategories(): Promise<Category[]> {
  const { data } = await http.get<ApiResponse<Category[]>>('/categories')
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data || []
}

export async function createCategory(name: string, color: string = '#667eea'): Promise<Category> {
  const { data } = await http.post<ApiResponse<Category>>('/categories', { name, color })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function updateCategory(categoryId: number, payload: { name?: string; color?: string }): Promise<Category> {
  const { data } = await http.patch<ApiResponse<Category>>(`/categories/${categoryId}`, payload)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function deleteCategory(categoryId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>(`/categories/${categoryId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function changeCategory(itemId: number, categoryId: number): Promise<void> {
  const { data } = await http.patch<ApiResponse<void>>(`/mailbox/items/${itemId}/category`, { categoryId })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

export async function removeItemCategory(itemId: number, categoryId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>(`/mailbox/items/${itemId}/categories/${categoryId}`)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
}

// ============ AI & Agent API ============
export async function generateAiReplyDraft(mailId: number): Promise<AgentTaskResponse> {
  const { data } = await http.post<ApiResponse<AgentTaskResponse>>(`/ai/mails/${mailId}/reply-draft`, undefined, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function generateAiSummary(mailId: number): Promise<AgentTaskResponse> {
  const { data } = await http.post<ApiResponse<AgentTaskResponse>>(`/ai/mails/${mailId}/summary`, undefined, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function retryMailAnalysis(itemId: number): Promise<{ status: string }> {
  const { data } = await http.post<ApiResponse<{ status: string }>>(`/analysis/mail-items/${itemId}/retry`, undefined, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function getAgentHealth(): Promise<AgentHealthResponse> {
  const { data } = await http.get<ApiResponse<AgentHealthResponse>>('/agent/health')
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function chatWithAgent(payload: {
  sessionId?: string
  scope: 'CURRENT_MAIL' | 'GLOBAL'
  message: string
  mailItemId?: number
  context?: Record<string, unknown>
}): Promise<AgentChatResponse> {
  const { data } = await http.post<ApiResponse<AgentChatResponse>>('/agent/chat', payload, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function executeAgentAction(payload: {
  actionId: string
  confirmed: boolean
  type: string
  payload: Record<string, unknown>
}): Promise<AgentActionExecuteResponse> {
  const { data } = await http.post<ApiResponse<AgentActionExecuteResponse>>('/agent/actions/execute', payload)
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function aiCompose(payload: AiComposePayload): Promise<AiComposeResponse> {
  const { data } = await http.post<ApiResponse<AiComposeResponse>>('/ai/compose', payload, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message || 'AI 写邮件失败')
  }
  return data.data
}

export async function aiRewrite(payload: AiRewritePayload): Promise<AiRewriteResponse> {
  const { data } = await http.post<ApiResponse<AiRewriteResponse>>('/ai/rewrite', payload, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message || 'AI 润色失败')
  }
  return data.data
}

export async function aiPreSendCheck(payload: PreSendCheckPayload): Promise<PreSendCheckResponse> {
  const { data } = await http.post<ApiResponse<PreSendCheckResponse>>('/ai/pre-send-check', payload, {
    timeout: 7000
  })
  if (data.code !== 0) {
    throw new Error(data.message || '发送前检查失败')
  }
  return data.data
}

export async function getDailyBriefing(accountId?: number | null): Promise<DailyBriefingResponse> {
  const { data } = await http.post<ApiResponse<DailyBriefingResponse>>(
    '/ai/briefing',
    {},
    {
      params: accountId ? { accountId } : undefined,
      timeout: 35000
    }
  )
  if (data.code !== 0) {
    throw new Error(data.message || '生成今日简报失败')
  }
  return data.data
}
