// ============ Auth & User ============
export interface UserSettings {
  aiEnabled: boolean
  agentAutoWriteEnabled: boolean
  preSendCheckEnabled?: boolean
  llmProvider?: string | null
  llmBaseUrl?: string | null
  llmModel?: string | null
  hasApiKey?: boolean
  apiKeyMasked?: string | null
}

export interface UpdateUserSettingsPayload extends Partial<UserSettings> {
  llmApiKey?: string
  clearApiKey?: boolean
}

export interface TestLlmPayload {
  llmProvider?: string | null
  llmBaseUrl?: string | null
  llmModel?: string | null
  llmApiKey?: string | null
}

export interface TestLlmResponse {
  ok: boolean
  provider: string
  model: string
  latencyMs: number
  message: string
}

export interface ReanalyzeRecentResponse {
  queuedCount: number
  checkedCount: number
  status: string
}

export interface UserProfile {
  id: number
  email: string
  username: string
  status?: string
  settings?: UserSettings
}

// ============ Categories ============
export interface CategoryBrief {
  id: number | null
  name: string
  color: string
}

export interface Category {
  id: number
  name: string
  color: string
  sortOrder?: number
  count?: number
}

// ============ Mail Accounts ============
export type MailAccountProvider = 'GMAIL' | 'QQ' | 'PROJECT' | 'CUSTOM' | 'NATIVE'
export type ImapSecurity = 'SSL' | 'STARTTLS' | 'NONE'
export type MailboxType = 'ACCOUNT' | 'NATIVE'

export interface MailAccount {
  id: number
  provider: MailAccountProvider
  email: string
  connected: boolean
  lastSyncedAt: string | null
  syncError: string | null
  preset?: string | null
  imapHost?: string | null
  imapPort?: number | null
  imapSecurity?: ImapSecurity | string | null
  smtpHost?: string | null
  smtpPort?: number | null
  smtpSecurity?: ImapSecurity | string | null
  displayName?: string | null
  isNative?: boolean
  nativeMailboxId?: number | string | null
}

// ============ Account-level Mailbox Tree ============
export type MailboxTreeProvider = 'IMAP' | 'GMAIL' | 'NATIVE'
export type MailboxTreeFolderKind = 'standard' | 'other'

/** GET /api/v1/mailbox/tree 的文件夹节点。 */
export interface MailboxTreeFolder {
  key: string
  label: string
  kind: MailboxTreeFolderKind
  count: number
  unreadCount: number
}

/** GET /api/v1/mailbox/tree 的账号节点。 */
export interface MailboxTreeAccount {
  accountId: number
  email: string
  provider: MailboxTreeProvider
  displayName: string
  connected: boolean
  status: string
  unreadCount: number
  folders: MailboxTreeFolder[]
}

export interface MailboxTreeResponse {
  accounts: MailboxTreeAccount[]
}

export interface ConnectMailAccountPayload {
  provider: Exclude<MailAccountProvider, 'GMAIL' | 'NATIVE'>
  email: string
  secret: string
  preset?: 'QQ' | 'CUSTOM' | 'PROJECT'
  imapHost?: string
  imapPort?: number
  imapSecurity?: ImapSecurity
  smtpHost?: string
  smtpPort?: number
  smtpSecurity?: ImapSecurity
}

export interface ImapSmtpTestPayload {
  provider: 'QQ' | 'CUSTOM' | 'PROJECT'
  email: string
  secret: string
  preset?: 'QQ' | 'CUSTOM' | 'PROJECT'
  imapHost?: string
  imapPort?: number
  imapSecurity?: ImapSecurity
  smtpHost?: string
  smtpPort?: number
  smtpSecurity?: ImapSecurity
}

export interface ImapFolderTestResult {
  remoteName: string
  localFolder: string
  messageCount: number
  unreadCount: number
}

export interface ImapSmtpTestResponse {
  ok: boolean
  imapOk: boolean
  imapMessage: string
  smtpOk: boolean
  smtpMessage: string
  preset: string
  imapHost: string
  imapPort: number
  imapSecurity: string
  smtpHost: string
  smtpPort: number
  smtpSecurity: string
  folders: ImapFolderTestResult[]
}

export interface SyncMailAccountResponse {
  imported: number
  accountId?: number
  syncStatus?: string
  lastSyncedAt?: string
  message?: string
}

// ============ API Keys ============
export type SendPolicy = 'FORBIDDEN' | 'APPROVAL_REQUIRED' | 'ALLOWED'
export type ApiKeyStatus = 'ACTIVE' | 'REVOKED'

export interface MailApiKey {
  id: number
  accountId: number
  name: string
  keyPrefix: string
  readEnabled: boolean
  sendPolicy: SendPolicy
  status: ApiKeyStatus
  createdAt: string
  lastUsedAt?: string | null
  revokedAt?: string | null
  revokedReason?: string | null
  /** 签发时显式声明的内置 Bot；null/缺省表示外部使用，仅用于归因显示。 */
  bot?: { botId: string; name: string } | null
}

export interface IssueMailApiKeyPayload {
  name: string
  readEnabled: boolean
  sendPolicy: SendPolicy
  /** 可选的内置 Bot 绑定；不传表示外部使用。 */
  botId?: string
}

export interface IssueMailApiKeyResponse {
  key: MailApiKey
  plaintextKey: string
}

/** 后端 /mailboxes/{type}/{id}/agent-keys 的返回结构。 */
export interface AgentKeyDto {
  keyId: number
  keyPrefix: string
  name: string
  mailbox: {
    type: MailboxType
    id: number
    address: string
    provider: string
  }
  permissions: {
    read: boolean
    sendPolicy: SendPolicy
    canSendDirectly: boolean
    requiresApproval: boolean
  }
  status: ApiKeyStatus
  createdAt: string
  lastUsedAt?: string | null
  revokedAt?: string | null
  revokedReason?: string | null
  bot?: { botId: string; name: string } | null
}

export interface IssuedAgentKeyDto {
  key: string
  agentKey: AgentKeyDto
}

// ============ Send Approvals ============
export type SendApprovalStatus =
  | 'PENDING'
  | 'APPROVED'
  | 'SUBMITTING'
  | 'SUBMITTED'
  | 'FAILED'
  | 'UNKNOWN'
  | 'REJECTED'
  | 'CANCELLED'

export interface SendApprovalAttachment {
  id: number
  fileName: string
  mimeType?: string
  fileSize: number
  downloadUrl?: string | null
}

export interface AgentRecipientsDto {
  to: string[]
  cc: string[]
  bcc: string[]
}

export interface AgentApprovalSummaryDto {
  requestId: string
  mailboxId: number
  mailboxEmail: string
  keyId: string
  subject: string
  recipients: AgentRecipientsDto
  status: SendApprovalStatus
  attachmentCount: number
  attempts: number
  createdAt: string
  updatedAt?: string | null
  submittedAt?: string | null
}

export interface AgentApprovalDetailDto extends AgentApprovalSummaryDto {
  mailboxKind: string
  sendPolicy: SendPolicy
  contentText: string
  contentHtml?: string | null
  attachments: Array<{
    id: number
    name: string
    mimeType?: string
    fileSize: number
    sha256?: string
    downloadUrl?: string | null
  }>
  result?: {
    status: string
    mailId?: number | null
    messageNo?: string | null
    submitted?: string[]
    error?: string | null
  } | null
  errorMessage?: string | null
  rejectReason?: string | null
  cancelReason?: string | null
  approvedAt?: string | null
  rejectedAt?: string | null
  cancelledAt?: string | null
  submittingAt?: string | null
  completedAt?: string | null
}

export interface SendApproval {
  id: string
  status: SendApprovalStatus
  accountId: number
  accountEmail: string
  apiKeyId?: string | null
  to: string[]
  cc?: string[]
  bcc?: string[]
  subject: string
  contentText?: string
  contentHtml?: string | null
  attachments?: SendApprovalAttachment[]
  attachmentCount: number
  requestedAt: string
  updatedAt?: string | null
  decidedAt?: string | null
  rejectionReason?: string | null
  cancelReason?: string | null
  attempts: number
  executionStatus?: string | null
  executionError?: string | null
  resultMailId?: number | null
}

export interface SendApprovalPage {
  records: SendApproval[]
  total: number
  page: number
  pageSize: number
}

export interface DecideSendApprovalPayload {
  reason?: string
}

// ============ Native Mailboxes ============
export type NativeMailboxStatus = 'ACTIVE' | 'DELETING' | 'DELETED' | string

export interface NativeMailbox {
  id: number | string
  accountId: number
  address: string
  localPart?: string
  displayName?: string | null
  domain?: string | null
  status: NativeMailboxStatus
  generation?: number
  createdAt: string
  deletedAt?: string | null
}

export interface CreateNativeMailboxPayload {
  localPart: string
  displayName?: string
}

export interface NativeMailboxDeleteResult {
  id: number | string
  address: string
  status: 'DELETED'
  alreadyDeleted: boolean
  deletedAt: string
  revokedKeyCount?: number
  cancelledApprovalCount?: number
  purgedMailCount?: number
}

interface MailAccountSource {
  accountId?: number | null
  accountEmail?: string | null
}

// ============ Mailbox Tree ============
/** GET /api/v1/mailbox/tree 的账号节点。provider 已被 Core 归一为 NATIVE / GMAIL / IMAP。 */
export interface MailboxTreeAccount {
  accountId: number
  email: string
  provider: MailboxTreeProvider
  displayName: string
  connected: boolean
  status: string
  unreadCount: number
  folders: MailboxTreeFolder[]
}

export interface MailboxTreeFolder {
  key: string
  label: string
  kind: MailboxTreeFolderKind
  count: number
  unreadCount: number
}

export interface MailboxTreeResponse {
  accounts: MailboxTreeAccount[]
}

// ============ Mailbox Items ============
export interface MailboxItem extends MailAccountSource {
  itemId: number
  mailId: number
  senderEmail: string
  subject: string
  preview: string
  folder: string
  read: boolean
  starred: boolean
  priority: string
  hasAttachment: boolean
  receivedAt: string
  // Workspace AI 增强字段（AI 开启时填充）
  summaryPreview?: string
  category?: CategoryBrief
  categories?: CategoryBrief[]
  analysisStatus?: string
  riskLevel?: string
}

/**
 * 单封邮件的外部 Key 使用归因。归因只来自允许的读取审计与精确匹配的已提交发信，
 * 不携带 Bot 身份推断或完整 Key；bot 仅在该 Key 签发时显式绑定且确有真实记录时出现。
 */
export interface MailKeyAttributionEntry {
  operation: 'READ_DETAIL' | 'SEND' | string
  maskedKey: string | null
  occurredAt: string
  bot?: { botId: string; name: string } | null
}

export interface MailItemKeyAttribution {
  itemId: number
  accountId: number | null
  entries: MailKeyAttributionEntry[]
}

export interface MailDetail extends MailAccountSource {
  mailId: number
  itemId: number
  messageNo: string
  senderEmail: string
  replyTo?: string | null
  subject: string
  contentText: string
  contentHtml: string | null
  folder: string
  read: boolean
  starred: boolean
  priority: string
  sentAt: string
  recipients: string[]
  attachments: Attachment[]
  aiResults: Array<Record<string, unknown>>
  categories?: CategoryBrief[]
}

export interface WorkspaceMailDetail extends MailAccountSource {
  itemId: number
  mailId: number
  folder: string
  senderEmail: string
  recipients: string[]
  subject: string
  contentText: string
  contentHtml: string | null
  read: boolean
  starred: boolean
  priority: string
  analysis: {
    status: string
    summary: string[]
    category: CategoryBrief
    categories: CategoryBrief[]
    junk: boolean
    riskLevel: string
    riskHints: string[]
    priorityScore: number | null
    mode?: string | null
    provider?: string | null
    model?: string | null
    fallbackReason?: string | null
  }
  attachments: Attachment[]
  agent: {
    currentMailAgentAvailable: boolean
  }
  sentAt: string
}

export interface Attachment {
  id: number
  fileName: string
  mimeType: string
  fileSize: number
  downloadUrl: string
}

export interface PendingAttachment {
  pendingAttachmentId: number
  fileName: string
  mimeType: string
  fileSize: number
  status: string
}

export interface ThreadMessage {
  mailId: number
  senderEmail: string
  subject: string
  contentText: string
  sentAt: string
  parentMailId: number | null
  threadId: number | null
}

// ============ Send Mail ============
export interface SendMailPayload {
  accountId?: number
  to: string[]
  cc?: string[]
  bcc?: string[]
  subject: string
  contentText: string
  contentHtml?: string
  pendingAttachmentIds?: number[]
  parentMailId?: number
}

export interface MailSendResponse {
  mailId: number
  messageNo: string
  delivery: {
    delivered: string[]
    failed: string[]
    submitted?: string[]
  }
}

// ============ Search ============
export interface AdvancedSearchParams {
  accountId?: number
  keyword?: string
  folder?: string
  categoryId?: number
  starred?: boolean
  sender?: string
  read?: boolean
  dateFrom?: string
  dateTo?: string
  page?: number
  pageSize?: number
}

// ============ Notifications ============
export interface NotificationPollResponse {
  unreadCount: number
  newMailCount: number
  inboxCount: number
  junkCount: number
  unreadByLabel: Record<string, number>
  cursor: string
}

// ============ Bots / Bot Sessions ============
/** 内置 Bot 的稳定标识由 C2 的 GET /api/v1/bots 返回。 */
export interface BotSummary {
  id: string
  name: string
  description?: string | null
}

export type BotSessionKind = 'chat' | 'run'
/** 中栏筛选：all/chat/run 对应 C2 的 ?kind= 参数。 */
export type BotSessionFilter = 'all' | BotSessionKind

/** 中栏会话摘要，字段与 BotSessionSummary 对齐。 */
export interface BotSessionSummary {
  id: number
  botId: string
  title: string
  kind: BotSessionKind | string
  preview?: string | null
  lastMessageRole?: string | null
  lastMessageAt: string
  createdAt: string
  updatedAt: string
}

/** 右栏消息，toolCalls 是 C2 原样透传的 JSON。 */
export interface BotMessageView {
  id: number
  role: 'user' | 'assistant' | 'tool' | 'system' | string
  content: string
  toolCalls?: unknown
  createdAt: string
}

export interface BotSessionDetail {
  id: number
  botId: string
  title: string
  kind: BotSessionKind | string
  createdAt: string
  updatedAt: string
  lastMessageAt: string
  messages: BotMessageView[]
}

export interface CreateBotSessionPayload {
  title?: string
  kind?: 'chat'
}

// ============ AI & Agent ============
export interface AgentTaskResponse {
  task: string
  status: string
  result: Record<string, unknown>
  steps?: Array<{ name: string; detail: string }>
}

export interface AgentHealthResponse {
  globalEnabled: boolean
  userAiEnabled: boolean
  agentAutoWriteEnabled: boolean
  reachable: boolean
  status: string
  pluginVersion: string
  provider: string
  model: string
  llmConfigured?: boolean
  capabilities: Record<string, unknown>
  llmUsage: Record<string, unknown>
}

export interface AgentPendingAction {
  actionId: string
  type: 'SET_PRIORITY' | 'SET_CATEGORY' | 'MOVE_TO_JUNK' | 'MARK_READ' | string
  label: string
  payload: Record<string, unknown>
  reason: string
  status: 'PENDING' | 'EXECUTED' | 'CANCELLED' | 'FAILED' | string
  execution?: string
}

export interface AgentToolCall {
  tool: string
  status: string
  source?: string
  input?: Record<string, unknown>
  output?: Record<string, unknown>
  error?: string
}

export interface AgentChatResponse {
  sessionId: string
  status: 'SUCCEEDED' | 'DISABLED' | 'FAILED' | 'PARTIAL' | string
  answer: string
  mode?: string
  provider?: string | null
  model?: string | null
  fallbackReason?: string | null
  toolCalls: AgentToolCall[]
  pendingActions: AgentPendingAction[]
  /** C2 回传的 Bot 会话 ID；与旧的动作 sessionId 不是同一个值。 */
  botSessionId?: number | null
  /** 助手消息落库失败时为 true，用户轮次已保留。 */
  retryable?: boolean
}

export interface AgentActionExecuteResponse {
  status: string
  actionId: string
  execution: string
  message: string
  details?: Record<string, unknown>
}

// ============ Workspace API ============
export interface WorkspaceView {
  key: string
  label: string
  count: number
}

export interface WorkspaceViewResponse {
  views: WorkspaceView[]
  folders: WorkspaceView[]
  categories: Category[]
}

// ============ AI Writing, Pre-Send & Briefing ============
export type WritingTone = 'FORMAL' | 'FRIENDLY' | 'CONCISE' | 'APOLOGY' | 'URGENT'
export type WritingLanguage = 'ZH' | 'EN'
export type RewriteAction = 'FORMAL' | 'CONCISE' | 'EXPAND' | 'PROOFREAD' | 'TRANSLATE_EN' | 'TRANSLATE_ZH'

export interface AiComposePayload {
  intent: string
  tone: WritingTone
  language: WritingLanguage
  recipients?: string[]
  context?: string
}

export interface AiComposeResponse {
  subject: string
  content: string
  mode: string
  provider: string
  model: string
  fallbackReason?: string | null
}

export interface AiRewritePayload {
  content: string
  action: RewriteAction
  subject?: string
}

export interface AiRewriteResponse {
  content: string
  mode: string
  provider: string
  model: string
  fallbackReason?: string | null
}

export interface PreSendIssue {
  type: string
  severity: 'HIGH' | 'MEDIUM' | 'LOW' | string
  message: string
  suggestion: string
}

export interface PreSendCheckPayload {
  subject: string
  content: string
  recipients: string[]
  attachmentCount: number
}

export interface PreSendCheckResponse {
  needsAttention: boolean
  issues: PreSendIssue[]
  suggestedSubject?: string | null
  suggestedContent?: string | null
  mode: string
  provider?: string
  model?: string
  fallbackReason?: string | null
}

export interface BriefingTodoItem {
  title: string
  deadline?: string | null
  priority: string
  mailItemId?: number | null
  subject?: string | null
}

export interface DailyBriefingResponse {
  overview: string
  highlights: string[]
  todos: BriefingTodoItem[]
  mailCount: number
  unreadCount: number
  mode: string
  provider: string
  model: string
  fallbackReason?: string | null
}
