import type { MailboxTreeAccount } from '../../types/mail'

/** Agent Mail 左栏只展示这三个标准文件夹，其余文件夹留在 Core。 */
export const AGENT_FOLDER_KEYS = ['INBOX', 'SENT', 'DRAFTS'] as const

export type AgentFolderKey = typeof AGENT_FOLDER_KEYS[number]

export const AGENT_FOLDER_LABELS: Record<AgentFolderKey, string> = {
  INBOX: '收件箱',
  SENT: '已发送',
  DRAFTS: '草稿'
}

export type AgentMailScope =
  | { kind: 'all' }
  | { kind: 'folder'; accountId: number; folder: AgentFolderKey }

export const isAgentFolder = (value: string): value is AgentFolderKey =>
  (AGENT_FOLDER_KEYS as readonly string[]).includes(value)

export const agentFolderLabel = (account: MailboxTreeAccount, key: AgentFolderKey): string =>
  account.folders.find(folder => folder.key === key)?.label || AGENT_FOLDER_LABELS[key]

export const sameScope = (left: AgentMailScope, right: AgentMailScope): boolean =>
  left.kind === 'all'
    ? right.kind === 'all'
    : right.kind === 'folder' && left.accountId === right.accountId && left.folder === right.folder
