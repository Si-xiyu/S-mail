import type { MailboxItem, MailboxTreeAccount } from '../../types/mail'

export interface AgentInboxPage {
  account: MailboxTreeAccount
  items: MailboxItem[]
}

const receivedTime = (value: string): number => {
  const timestamp = new Date(value).getTime()
  return Number.isNaN(timestamp) ? 0 : timestamp
}

/**
 * All 视图只拿每个地址收件箱的第 1 页，在客户端合并并按接收时间倒序。
 * 这是审阅视图，不冒充跨账号分页：每个地址的第一页构成上限。
 */
export const mergeInboxPages = (pages: AgentInboxPage[]): MailboxItem[] =>
  pages
    .flatMap(({ account, items }) =>
      items.map(item => ({
        ...item,
        accountId: item.accountId ?? account.accountId,
        accountEmail: item.accountEmail || account.email
      }))
    )
    .sort((left, right) =>
      receivedTime(right.receivedAt) - receivedTime(left.receivedAt) || right.itemId - left.itemId
    )
