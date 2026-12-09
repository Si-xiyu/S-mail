import axios, { AxiosError } from 'axios'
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
  AgentApprovalDetailDto,
  AgentApprovalSummaryDto,
  AgentKeyDto,
  BotSessionDetail,
  BotSessionFilter,
  BotSessionSummary,
  BotSummary,
  Category,
  CreateBotSessionPayload,
  CreateNativeMailboxPayload,
  DailyBriefingResponse,
  ConnectMailAccountPayload,
  DecideSendApprovalPayload,
  ImapSmtpTestPayload,
  ImapSmtpTestResponse,
  IssuedAgentKeyDto,
  IssueMailApiKeyPayload,
  IssueMailApiKeyResponse,
  MailAccount,
  MailApiKey,
  MailDetail,
  MailboxItem,
  MailboxTreeResponse,
  MailItemKeyAttribution,
  MailSendResponse,
  NativeMailbox,
  NativeMailboxDeleteResult,
  NotificationPollResponse,
  PendingAttachment,
  PreSendCheckPayload,
  PreSendCheckResponse,
  ReanalyzeRecentResponse,
  SendApproval,
  SendApprovalPage,
  SendApprovalStatus,
  SendMailPayload,
  SyncMailAccountResponse,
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

const http = axios.create({
  baseURL: '/api/v1',
  timeout: 15000
})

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

export async function reanalyzeRecentMails(limit: number = 10): Promise<ReanalyzeRecentResponse> {
  const { data } = await http.post<ApiResponse<ReanalyzeRecentResponse>>('/analysis/reanalyze-recent', null, {
    params: { limit }
  })
  if (data.code !== 0) {
    throw new Error(data.message || '提交重新分析失败')
  }
  return data.data
}

// ============ 邮箱账号 API ============
export async function listMailAccounts(): Promise<MailAccount[]> {
  const { data } = await http.get<ApiResponse<MailAccount[]>>('/mail-accounts')
  if (data.code !== 0) throw new ApiError(data.message)
  return data.data
}

/**
 * Core 左栏的账号级邮箱树：账号、标准文件夹、其他文件夹与各自未读数。
 * 未读数为服务端聚合值，前端不自行累加。
 */
export async function getMailboxTree(): Promise<MailboxTreeResponse> {
  const { data } = await http.get<ApiResponse<MailboxTreeResponse>>('/mailbox/tree')
  if (data.code !== 0) throw new ApiError(data.message || '无法读取邮箱树')
  return { accounts: data.data?.accounts || [] }
}

export async function connectMailAccount(payload: ConnectMailAccountPayload): Promise<{ id: number }> {
  const { data } = await http.post<ApiResponse<{ id: number }>>('/mail-accounts', payload, { timeout: 45000 })
  if (data.code !== 0) throw new ApiError(data.message)
  return data.data
}

export async function testImapSmtpConnection(payload: ImapSmtpTestPayload): Promise<ImapSmtpTestResponse> {
  const { data } = await http.post<ApiResponse<ImapSmtpTestResponse>>('/mail-accounts/test', payload, {
    timeout: 45000
  })
  if (data.code !== 0) throw new ApiError(data.message || '连接测试失败')
  return data.data
}

export async function beginGmailAuthorization(): Promise<string> {
  const { data } = await http.post<ApiResponse<{ url: string }>>('/mail-accounts/gmail/authorize')
  if (data.code !== 0) throw new ApiError(data.message)
  return data.data.url
}

export async function syncMailAccount(accountId: number): Promise<SyncMailAccountResponse> {
  const { data } = await http.post<ApiResponse<SyncMailAccountResponse>>(
    `/mail-accounts/${accountId}/sync`, undefined, { timeout: 180000 }
  )
  if (data.code !== 0) throw new ApiError(data.message)
  return data.data
}

export async function disconnectMailAccount(accountId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>(`/mail-accounts/${accountId}`, { timeout: 30000 })
  if (data.code !== 0) throw new ApiError(data.message)
}

// ============ 邮箱级 API Key ============
const mapAgentKey = (dto: AgentKeyDto): MailApiKey => ({
  id: dto.keyId,
  accountId: dto.mailbox.id,
  name: dto.name,
  keyPrefix: dto.keyPrefix,
  readEnabled: dto.permissions.read,
  sendPolicy: dto.permissions.sendPolicy,
  status: dto.status,
  createdAt: dto.createdAt,
  lastUsedAt: dto.lastUsedAt,
  revokedAt: dto.revokedAt,
  revokedReason: dto.revokedReason,
  bot: dto.bot ?? null
})

const mailboxKeysPath = (accountId: number) => `/mailboxes/ACCOUNT/${accountId}/agent-keys`

export async function listMailboxApiKeys(accountId: number): Promise<MailApiKey[]> {
  const { data } = await http.get<ApiResponse<AgentKeyDto[]>>(mailboxKeysPath(accountId))
  if (data.code !== 0) throw new ApiError(data.message || '无法读取 API Key')
  return (data.data || []).map(mapAgentKey)
}

export async function issueMailboxApiKey(
  accountId: number,
  payload: IssueMailApiKeyPayload
): Promise<IssueMailApiKeyResponse> {
  const { data } = await http.post<ApiResponse<IssuedAgentKeyDto>>(mailboxKeysPath(accountId), {
    name: payload.name,
    readAllowed: payload.readEnabled,
    sendPolicy: payload.sendPolicy,
    botId: payload.botId || undefined
  })
  if (data.code !== 0) throw new ApiError(data.message || '签发 API Key 失败')
  return {
    key: mapAgentKey(data.data.agentKey),
    plaintextKey: data.data.key
  }
}

export async function revokeMailboxApiKey(accountId: number, keyId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>(`${mailboxKeysPath(accountId)}/${keyId}`)
  if (data.code !== 0) throw new ApiError(data.message || '撤销 API Key 失败')
}

// ============ 发信审批 ============
const mapApprovalSummary = (dto: AgentApprovalSummaryDto): SendApproval => ({
  id: dto.requestId,
  status: dto.status,
  accountId: dto.mailboxId,
  accountEmail: dto.mailboxEmail,
  apiKeyId: dto.keyId,
  to: dto.recipients?.to || [],
  cc: dto.recipients?.cc || [],
  bcc: dto.recipients?.bcc || [],
  subject: dto.subject,
  attachmentCount: dto.attachmentCount ?? 0,
  requestedAt: dto.createdAt,
  updatedAt: dto.updatedAt,
  attempts: dto.attempts ?? 0
})

const mapApprovalDetail = (dto: AgentApprovalDetailDto): SendApproval => ({
  ...mapApprovalSummary(dto),
  contentText: dto.contentText,
  contentHtml: dto.contentHtml,
  attachments: (dto.attachments || []).map(item => ({
    id: item.id,
    fileName: item.name,
    mimeType: item.mimeType,
    fileSize: item.fileSize,
    downloadUrl: item.downloadUrl
  })),
  decidedAt: dto.approvedAt || dto.rejectedAt || dto.cancelledAt || null,
  rejectionReason: dto.rejectReason,
  cancelReason: dto.cancelReason,
  executionStatus: dto.result?.status || null,
  executionError: dto.errorMessage || dto.result?.error || null,
  resultMailId: dto.result?.mailId ?? null
})

export async function listSendApprovals(params: {
  status?: SendApprovalStatus | 'ALL'
  accountId?: number
  page?: number
  pageSize?: number
} = {}): Promise<SendApprovalPage> {
  const { data } = await http.get<ApiResponse<PageResponse<AgentApprovalSummaryDto>>>('/agent/approvals', {
    params: {
      mailboxId: params.accountId,
      status: !params.status || params.status === 'ALL' ? undefined : params.status,
      page: params.page ?? 1,
      pageSize: params.pageSize ?? 20
    }
  })
  if (data.code !== 0) throw new ApiError(data.message || '无法读取发信审批')
  return {
    records: (data.data.records || []).map(mapApprovalSummary),
    total: data.data.total,
    page: data.data.page,
    pageSize: data.data.pageSize
  }
}

export async function getSendApproval(approvalId: string): Promise<SendApproval> {
  const { data } = await http.get<ApiResponse<AgentApprovalDetailDto>>(`/agent/approvals/${encodeURIComponent(approvalId)}`)
  if (data.code !== 0) throw new ApiError(data.message || '无法读取审批详情')
  return mapApprovalDetail(data.data)
}

export async function approveSendApproval(approvalId: string): Promise<SendApproval> {
  const { data } = await http.post<ApiResponse<AgentApprovalDetailDto>>(
    `/agent/approvals/${encodeURIComponent(approvalId)}/approve`
  )
  if (data.code !== 0) throw new ApiError(data.message || '批准发信失败')
  return mapApprovalDetail(data.data)
}

export async function rejectSendApproval(
  approvalId: string,
  payload: DecideSendApprovalPayload = {}
): Promise<SendApproval> {
  const { data } = await http.post<ApiResponse<AgentApprovalDetailDto>>(
    `/agent/approvals/${encodeURIComponent(approvalId)}/reject`, payload
  )
  if (data.code !== 0) throw new ApiError(data.message || '拒绝发信失败')
  return mapApprovalDetail(data.data)
}

export async function retrySendApproval(approvalId: string): Promise<SendApproval> {
  const { data } = await http.post<ApiResponse<AgentApprovalDetailDto>>(
    `/agent/approvals/${encodeURIComponent(approvalId)}/retry`, { confirmResubmit: true }
  )
  if (data.code !== 0) throw new ApiError(data.message || '重新提交审批失败')
  return mapApprovalDetail(data.data)
}

export async function downloadApprovalAttachment(
  approvalId: string,
  attachmentId: number,
  fileName: string
): Promise<void> {
  const response = await http.get<Blob>(
    `/agent/approvals/${encodeURIComponent(approvalId)}/attachments/${attachmentId}`,
    { responseType: 'blob' }
  )
  const url = URL.createObjectURL(response.data)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 0)
}

// ============ 原生邮箱 ============
export async function listNativeMailboxes(): Promise<NativeMailbox[]> {
  const { data } = await http.get<ApiResponse<NativeMailbox[]>>('/native-mailboxes')
  if (data.code !== 0) throw new ApiError(data.message || '无法读取原生邮箱')
  return data.data || []
}

export async function createNativeMailbox(payload: CreateNativeMailboxPayload): Promise<NativeMailbox> {
  const { data } = await http.post<ApiResponse<NativeMailbox>>('/native-mailboxes', payload, { timeout: 45000 })
  if (data.code !== 0) throw new ApiError(data.message || '创建原生邮箱失败')
  return data.data
}

export async function deleteNativeMailbox(
  mailboxId: number | string,
  confirmAddress: string
): Promise<NativeMailboxDeleteResult> {
  const { data } = await http.delete<ApiResponse<NativeMailboxDeleteResult>>(
    `/native-mailboxes/${encodeURIComponent(String(mailboxId))}`,
    { data: { confirmAddress }, timeout: 60000 }
  )
  if (data.code !== 0) throw new ApiError(data.message || '永久删除邮箱失败')
  return data.data
}

// ============ 基础邮箱 & Workspace API ============
export async function listMailbox(
  folder: string = 'INBOX',
  page: number = 1,
  pageSize: number = 20
): Promise<PageResponse<MailboxItem>> {
  const { data } = await http.get<ApiResponse<PageResponse<MailboxItem>>>('/mailbox', {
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

/** 邮箱树读取统一使用「邮箱账号 API」一节的 getMailboxTree，避免重复实现。 */

/**
 * Agent Mail「All」聚合收件箱：服务端在一条作用域严格的查询里同时给出当前页和
 * 准确总数，避免按地址逐个 OFFSET 扫描。可选 `accountId` 只取一个原生地址。
 */
export async function listAgentInbox(
  page: number = 1,
  pageSize: number = 20,
  accountId?: number
): Promise<PageResponse<MailboxItem>> {
  const { data } = await http.get<ApiResponse<PageResponse<MailboxItem>>>('/mailbox/agent-inbox', {
    params: { page, pageSize, accountId }
  })
  if (data.code !== 0) {
    throw new ApiError(data.message || '加载 Agent 收件箱失败')
  }
  return {
    ...data.data,
    records: data.data.records || []
  }
}

/** 单个账号 + 文件夹的邮件列表，供 Agent Mail 审阅视图使用。 */
export async function listAccountMailbox(
  accountId: number,
  folder: string = 'INBOX',
  page: number = 1,
  pageSize: number = 20
): Promise<PageResponse<MailboxItem>> {
  const { data } = await http.get<ApiResponse<PageResponse<MailboxItem>>>('/mailbox', {
    params: { accountId, folder, page, pageSize }
  })
  if (data.code !== 0) {
    throw new ApiError(data.message || '加载 Agent 邮箱失败')
  }
  return {
    ...data.data,
    records: data.data.records || []
  }
}

/** 单封邮件的外部 Key 使用归因，只返回当前用户同一邮箱内的真实事件。 */
export async function getMailItemKeyAttribution(itemId: number): Promise<MailItemKeyAttribution> {
  const { data } = await http.get<ApiResponse<MailItemKeyAttribution>>(
    `/mailbox/items/${itemId}/key-attribution`
  )
  if (data.code !== 0) {
    throw new ApiError(data.message || '无法读取 Key 归因')
  }
  return data.data
}

export async function getWorkspaceViews(): Promise<WorkspaceViewResponse> {
  const { data } = await http.get<ApiResponse<WorkspaceViewResponse>>('/workspace/views')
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
  accountId?: number
): Promise<PageResponse<MailboxItem>> {
  const { data } = await http.get<ApiResponse<PageResponse<MailboxItem & { summaryPreview?: string }>>>('/workspace/mail-items', {
    params: { view, categoryId, keyword: keyword || undefined, page, pageSize, accountId }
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

export async function getWorkspaceMailItemDetail(itemId: number, accountId?: number): Promise<WorkspaceMailDetail> {
  const { data } = await http.get<ApiResponse<WorkspaceMailDetail>>(`/workspace/mail-items/${itemId}`, {
    params: { accountId }
  })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function getMailDetail(mailId: number, accountId?: number): Promise<MailDetail> {
  const { data } = await http.get<ApiResponse<MailDetail>>(`/mails/${mailId}`, { params: { accountId } })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function getMailDetailByItem(itemId: number, accountId?: number): Promise<MailDetail> {
  const { data } = await http.get<ApiResponse<MailDetail>>(`/mails/items/${itemId}`, { params: { accountId } })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data
}

export async function sendMail(payload: SendMailPayload): Promise<MailSendResponse> {
  try {
    const { data } = await http.post<ApiResponse<MailSendResponse>>('/mails/send', payload,
      payload.accountId !== undefined ? { timeout: 90000 } : undefined)
    if (data.code !== 0) throw new ApiError(data.message)
    return data.data
  } catch (error) {
    if (payload.accountId !== undefined && error instanceof ApiError && error.status === undefined) {
      throw new ApiError('无法确认发信结果，请先检查发件服务商的已发送记录再重试')
    }
    throw error
  }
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

export async function getMailThread(mailId: number, accountId?: number): Promise<ThreadMessage[]> {
  const { data } = await http.get<ApiResponse<ThreadMessage[]>>(`/mails/${mailId}/thread`, { params: { accountId } })
  if (data.code !== 0) {
    throw new Error(data.message)
  }
  return data.data || []
}

export async function getMailPath(mailId: number, accountId?: number): Promise<ThreadMessage[]> {
  const { data } = await http.get<ApiResponse<ThreadMessage[]>>(`/mails/${mailId}/path`, { params: { accountId } })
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
      accountId: query.accountId,
      folder: query.folder || undefined,
      categoryId: query.categoryId,
      starred: query.starred,
      sender: query.sender || undefined,
      read: query.read,
      dateFrom: query.dateFrom || undefined,
      dateTo: query.dateTo || undefined,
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

export async function downloadAttachment(attachmentId: number, fileName: string, accountId?: number): Promise<void> {
  const response = await http.get<Blob>(`/attachments/${attachmentId}/download`, {
    params: { accountId },
    responseType: 'blob'
  })
  const url = URL.createObjectURL(response.data)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 0)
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

// ============ Bots & Bot 会话 ============
export async function listBots(): Promise<BotSummary[]> {
  const { data } = await http.get<ApiResponse<BotSummary[]>>('/bots')
  if (data.code !== 0) throw new ApiError(data.message || '无法读取 Bot 列表')
  return data.data || []
}

export async function listBotSessions(
  botId: string,
  kind: BotSessionFilter = 'all'
): Promise<BotSessionSummary[]> {
  const { data } = await http.get<ApiResponse<BotSessionSummary[]>>(
    `/bots/${encodeURIComponent(botId)}/sessions`,
    { params: { kind } }
  )
  if (data.code !== 0) throw new ApiError(data.message || '无法读取会话列表')
  return data.data || []
}

export async function createBotSession(
  botId: string,
  payload: CreateBotSessionPayload = { kind: 'chat' }
): Promise<BotSessionDetail> {
  const { data } = await http.post<ApiResponse<BotSessionDetail>>(
    `/bots/${encodeURIComponent(botId)}/sessions`,
    payload
  )
  if (data.code !== 0) throw new ApiError(data.message || '无法创建会话')
  return data.data
}

export async function getBotSession(sessionId: number): Promise<BotSessionDetail> {
  const { data } = await http.get<ApiResponse<BotSessionDetail>>(`/sessions/${sessionId}`)
  if (data.code !== 0) throw new ApiError(data.message || '无法读取会话')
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
  /** C2 的 Bot 会话 ID；不传时由服务端新建。 */
  botSessionId?: number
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

export async function getDailyBriefing(): Promise<DailyBriefingResponse> {
  const { data } = await http.post<ApiResponse<DailyBriefingResponse>>('/ai/briefing', {}, {
    timeout: 35000
  })
  if (data.code !== 0) {
    throw new Error(data.message || '生成今日简报失败')
  }
  return data.data
}
