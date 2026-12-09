import type { listAccountMailbox } from '../../api/client'
import type { MailboxItem, MailboxTreeAccount } from '../../types/mail'

export interface AgentInboxPage {
  account: MailboxTreeAccount
  items: MailboxItem[]
}

const receivedTime = (value: string): number => {
  const timestamp = new Date(value).getTime()
  return Number.isNaN(timestamp) ? 0 : timestamp
}

export const mergeInboxPages = (pages: AgentInboxPage[]): MailboxItem[] => {
  const byId = new Map<number, MailboxItem>()
  for (const { account, items } of pages) {
    for (const item of items) {
      if (byId.has(item.itemId)) continue
      byId.set(item.itemId, {
        ...item,
        accountId: item.accountId ?? account.accountId,
        accountEmail: item.accountEmail || account.email
      })
    }
  }
  return [...byId.values()].sort((left, right) =>
    receivedTime(right.receivedAt) - receivedTime(left.receivedAt) || right.itemId - left.itemId
  )
}

export const collectAccountInbox = async (
  account: MailboxTreeAccount,
  pageSize: number,
  fetchPage: typeof listAccountMailbox,
  isCurrent: () => boolean
): Promise<AgentInboxPage> => {
  const items: MailboxItem[] = []
  // Exhaust the source before counting unique mailbox items across pages.
  for (let page = 1; isCurrent(); page += 1) {
    const result = await fetchPage(account.accountId, 'INBOX', page, pageSize)
    items.push(...result.records)
    if (page * result.pageSize >= result.total) break
  }
  return { account, items }
}
