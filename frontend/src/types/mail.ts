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
  defaultAccountId?: number | null
  mailDomain?: string
  selfProvisionEnabled?: boolean
  settings?: UserSettings
}

// ============ Mail Accounts & Providers ============
export type MailProviderType = 'SMARTMAIL' | 'GMAIL' | 'IMAP_SMTP' | string

export interface ProviderCapabilities {
  available: boolean
  phaseHint: string
  displayName: string
  description: string
  supportsOAuth: boolean
  supportsImapSmtp: boolean
  supportsSelfProvision: boolean
  supportsIncrementalSync: boolean
  supportsThreads: boolean
  supportsLabels: boolean
  supportsFolders: boolean
  supportsSend: boolean
}

export interface ProviderDescriptor {
  providerType: MailProviderType
  capabilities: ProviderCapabilities
  domain?: string | null
}

export interface MailAccount {
  id: number
  providerType: MailProviderType
  providerAccountId: string
  emailAddress: string
  displayName?: string | null
  status: 'ACTIVE' | 'DISCONNECTED' | 'AUTH_EXPIRED' | 'ERROR' | string
  syncStatus: string
  lastSyncedAt?: string | null
  lastError?: string | null
  isDefault: boolean
  unreadCount: number
  capabilities: ProviderCapabilities
  createdAt?: string
}

export interface ProvisionSmartMailPayload {
  prefix: string
  displayName?: string
  inviteCode?: string
}

export interface DisconnectAccountResponse {
  accountId: number
  status: string
  purgedData: boolean
  purgedItemsCount: number
  newDefaultAccountId?: number | null
}

export interface SyncAccountResponse {
  accountId: number
  status: string
  syncStatus: string
  fetchedCount: number
  message: string
  syncedAt: string
}

export interface ImapSmtpConnectPayload {
  emailAddress: string
  authCode: string
  displayName?: string
  preset?: 'QQ' | 'CUSTOM' | string
  imapHost?: string
  imapPort?: number
  imapSecurity?: 'SSL' | 'STARTTLS' | 'NONE' | string
  smtpHost?: string
  smtpPort?: number
  smtpSecurity?: 'SSL' | 'STARTTLS' | 'NONE' | string
}

export interface ImapSmtpTestResponse {
  ok: boolean
  imapOk: boolean
  imapMessage: string
  smtpOk: boolean
  smtpMessage: string
  resolvedPreset: string
  imapHost: string
  imapPort: number
  smtpHost: string
  smtpPort: number
  discoveredFolders: string[]
}

export interface MailAccountFolder {
  id: number
  remoteFolderName: string
  localFolder: string
  uidValidity?: number | null
  lastUid: number
  messageCount: number
  unreadCount: number
  syncStatus: string
  lastSyncedAt?: string | null
  lastError?: string | null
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

// ============ Mailbox Items ============
export interface MailboxItem {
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
  // Phase 1 多账户来源字段
  accountId?: number | null
  accountEmail?: string | null
  providerType?: MailProviderType | null
  syncStatus?: string
}

export interface MailDetail {
  mailId: number
  itemId: number
  messageNo: string
  senderEmail: string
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

export interface WorkspaceMailDetail {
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
  accountId?: number | null
  accountEmail?: string | null
  providerType?: MailProviderType | null
  syncStatus?: string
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
  to: string[]
  cc?: string[]
  bcc?: string[]
  subject: string
  contentText: string
  contentHtml?: string
  pendingAttachmentIds?: number[]
  parentMailId?: number
  accountId?: number | null
}

export interface MailSendResponse {
  mailId: number
  messageNo: string
  delivery: {
    delivered: string[]
    failed: string[]
  }
}

// ============ Search ============
export interface AdvancedSearchParams {
  keyword?: string
  folder?: string
  categoryId?: number
  starred?: boolean
  sender?: string
  read?: boolean
  dateFrom?: string
  dateTo?: string
  accountId?: number | null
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
  type: 'SET_PRIORITY' | 'SET_CATEGORY' | 'MOVE_TO_JUNK' | 'MARK_READ' | 'MARK_UNREAD' | 'STAR' | 'UNSTAR' | 'ARCHIVE' | 'RESTORE' | 'DELETE' | string
  label: string
  payload: Record<string, unknown>
  reason: string
  riskLevel?: 'LOW' | 'MEDIUM' | 'HIGH' | string
  expiresAt?: string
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
