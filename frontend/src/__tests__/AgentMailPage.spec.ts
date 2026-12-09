import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AgentMailPage from '../pages/AgentMailPage.vue'
import type { MailboxItem, MailboxTreeAccount, MailboxTreeFolder } from '../types/mail'
import { mergeInboxPages } from '../views/agent-mail/mergeInbox'

const mocks = vi.hoisted(() => ({
  getMailboxTree: vi.fn(),
  listAccountMailbox: vi.fn()
}))

vi.mock('../api/client', () => ({
  getMailboxTree: mocks.getMailboxTree,
  listAccountMailbox: mocks.listAccountMailbox
}))

const folders = (inboxUnread = 1): MailboxTreeFolder[] => [
  { key: 'INBOX', label: '收件箱', kind: 'standard', count: 2, unreadCount: inboxUnread },
  { key: 'DRAFTS', label: '草稿', kind: 'standard', count: 0, unreadCount: 0 },
  { key: 'SENT', label: '已发送', kind: 'standard', count: 1, unreadCount: 0 },
  { key: 'TRASH', label: '已删除', kind: 'standard', count: 0, unreadCount: 0 }
]

const agent = (
  accountId: number,
  email: string,
  overrides: Partial<MailboxTreeAccount> = {}
): MailboxTreeAccount => ({
  accountId,
  email,
  provider: 'NATIVE',
  displayName: 'Agent 邮箱',
  connected: true,
  status: 'ACTIVE',
  unreadCount: 1,
  folders: folders(),
  ...overrides
})

const mail = (overrides: Partial<MailboxItem>): MailboxItem => ({
  itemId: 1,
  mailId: 1,
  senderEmail: 'sender@example.com',
  subject: '示例主题',
  preview: '示例预览',
  folder: 'INBOX',
  read: true,
  starred: false,
  priority: 'NORMAL',
  hasAttachment: false,
  receivedAt: '2026-12-09T10:00:00',
  accountId: 10,
  accountEmail: 'agent-a@smail.example',
  ...overrides
})

const pageOf = (records: MailboxItem[], total = records.length, page = 1, pageSize = 20) => ({
  records,
  total,
  page,
  pageSize
})

const deferred = <T,>() => {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(done => { resolve = done })
  return { promise, resolve }
}

const rowIds = (wrapper: ReturnType<typeof mountPage>) =>
  wrapper.findAll('.mail-row').map(row => Number(row.attributes('data-item-id')))

const mountPage = () =>
  mount(AgentMailPage, {
    global: {
      stubs: {
        MailDetailDrawer: true
      }
    }
  })

describe('AgentMailPage', () => {
  beforeEach(() => {
    mocks.getMailboxTree.mockReset()
    mocks.listAccountMailbox.mockReset()
  })

  it('keeps only NATIVE accounts and merges inboxes by received time', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [
        agent(10, 'agent-a@smail.example'),
        agent(11, 'agent-b@smail.example', { unreadCount: 0 }),
        {
          accountId: 12,
          email: 'human@qq.com',
          provider: 'IMAP',
          displayName: 'QQ 邮箱',
          connected: true,
          status: 'ACTIVE',
          unreadCount: 3,
          folders: folders(3)
        },
        {
          accountId: 13,
          email: 'human@gmail.com',
          provider: 'GMAIL',
          displayName: 'Gmail',
          connected: true,
          status: 'ACTIVE',
          unreadCount: 0,
          folders: folders(0)
        }
      ]
    })
    mocks.listAccountMailbox.mockImplementation((accountId: number, folder: string) => {
      if (accountId === 10) {
        return Promise.resolve(pageOf([
          mail({ itemId: 1, mailId: 1, subject: 'A 较早', receivedAt: '2026-12-09T10:00:00' }),
          mail({ itemId: 2, mailId: 2, subject: 'A 较晚', receivedAt: '2026-12-09T12:00:00' })
        ]))
      }
      if (accountId === 11) {
        return Promise.resolve(pageOf([
          mail({
            itemId: 3,
            mailId: 3,
            subject: 'B 最新',
            receivedAt: '2026-12-09T13:00:00',
            accountId: 11,
            accountEmail: 'agent-b@smail.example'
          })
        ]))
      }
      return Promise.reject(new Error(`unexpected account ${accountId}/${folder}`))
    })

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('agent-a@smail.example')
    expect(wrapper.text()).toContain('agent-b@smail.example')
    expect(wrapper.text()).not.toContain('human@qq.com')
    expect(wrapper.text()).not.toContain('human@gmail.com')
    expect(mocks.listAccountMailbox).toHaveBeenCalledWith(10, 'INBOX', 1, 20)
    expect(mocks.listAccountMailbox).toHaveBeenCalledWith(11, 'INBOX', 1, 20)
    expect(mocks.listAccountMailbox).toHaveBeenCalledTimes(2)

    const rowIds = wrapper.findAll('.mail-row').map(row => row.attributes('data-item-id'))
    expect(rowIds).toEqual(['3', '2', '1'])
    expect(wrapper.findAll('.all-row')[0].classes()).toContain('active')
    expect(wrapper.get('.pagination').text()).toBe('1–3 / 3')
  })

  it('paginates the globally sorted unique rows across multiple pages of both addresses', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [agent(10, 'agent-a@smail.example'), agent(11, 'agent-b@smail.example')]
    })
    // Most of A's second source page is newer than even the first row from B.
    const source = (firstId: number) => Array.from({ length: 23 }, (_, index) => {
      const itemId = firstId - index
      return mail({
        itemId,
        accountId: null,
        accountEmail: null,
        receivedAt: new Date(Date.UTC(2026, 11, 9, 0, itemId)).toISOString()
      })
    })
    const first = source(60)
    const second = source(39).slice(1)
    second.push(second[19])
    mocks.listAccountMailbox.mockImplementation(async (accountId: number, _folder: string, page: number) => {
      const records = accountId === 10 ? first : second
      return pageOf(records.slice((page - 1) * 20, page * 20), records.length, page)
    })

    const wrapper = mountPage()
    await flushPromises()
    expect(rowIds(wrapper)).toEqual(first.slice(0, 20).map(item => item.itemId))
    expect(wrapper.get('.pagination').text()).toBe('1–20 / 44')
    expect(mocks.listAccountMailbox).toHaveBeenCalledWith(10, 'INBOX', 2, 20)
    expect(mocks.listAccountMailbox).toHaveBeenCalledWith(11, 'INBOX', 2, 20)

    await wrapper.get('[aria-label="下一页"]').trigger('click')
    expect(rowIds(wrapper)).toEqual(Array.from({ length: 20 }, (_, index) => 40 - index))
    await wrapper.get('.mail-row[data-item-id="37"]').trigger('click')
    expect(wrapper.get('.agent-thread').attributes('data-account-id')).toBe('11')
    expect(wrapper.get('.agent-thread').text()).toContain('agent-b@smail.example')

    await wrapper.get('[aria-label="下一页"]').trigger('click')
    expect(rowIds(wrapper)).toEqual([20, 19, 18, 17])
    expect(wrapper.get('.pagination').text()).toBe('41–44 / 44')
    expect(wrapper.get('[aria-label="下一页"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('.agent-thread').attributes('data-item-id')).toBe('')
    await wrapper.get('[aria-label="上一页"]').trigger('click')
    expect(wrapper.get('.pagination').text()).toBe('21–40 / 44')
    expect(mocks.listAccountMailbox).toHaveBeenCalledTimes(4)
  })

  it('keeps the newest refresh and selected folder when earlier requests finish late', async () => {
    const pendingInbox = deferred<ReturnType<typeof pageOf>>()
    const oldTree = deferred<{ accounts: MailboxTreeAccount[] }>()
    const newTree = deferred<{ accounts: MailboxTreeAccount[] }>()
    const account = agent(10, 'agent-a@smail.example')
    mocks.getMailboxTree
      .mockResolvedValueOnce({ accounts: [account] })
      .mockReturnValueOnce(oldTree.promise)
      .mockReturnValueOnce(newTree.promise)
    mocks.listAccountMailbox.mockImplementation(async (_accountId: number, folder: string, page: number) => {
      if (folder === 'SENT') return pageOf([mail({ itemId: 99, folder })])
      if (page === 2) return pendingInbox.promise
      return pageOf([mail({ itemId: 1 })], 50)
    })

    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.get('.agent-sidebar [aria-label="刷新 Agent 地址"]')
    await refresh.trigger('click')
    await refresh.trigger('click')
    await wrapper.get('[data-account-id="10"][data-folder="SENT"]').trigger('click')
    newTree.resolve({ accounts: [account] })
    await flushPromises()
    expect(rowIds(wrapper)).toEqual([99])

    oldTree.resolve({ accounts: [agent(11, 'stale@smail.example')] })
    pendingInbox.resolve(pageOf([mail({ itemId: 2 })], 50, 2))
    await flushPromises()
    expect(rowIds(wrapper)).toEqual([99])
    expect(wrapper.text()).not.toContain('stale@smail.example')
    expect(mocks.listAccountMailbox).not.toHaveBeenCalledWith(10, 'INBOX', 3, 20)
  })

  it('reports a later page failure and rebuilds the total on refresh', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [agent(10, 'agent-a@smail.example'), agent(11, 'agent-b@smail.example')]
    })
    let fail = true
    mocks.listAccountMailbox.mockImplementation(async (accountId: number, _folder: string, page: number) => {
      if (accountId === 11) return pageOf([mail({ itemId: 99, accountId: null, accountEmail: null })])
      if (page === 1) {
        return pageOf(Array.from({ length: 20 }, (_, index) => mail({ itemId: index + 1 })), 21)
      }
      if (fail) throw new Error('network error')
      return pageOf([mail({ itemId: 21 })], 21, 2)
    })

    const wrapper = mountPage()
    await flushPromises()
    expect(rowIds(wrapper)).toEqual([99])
    expect(wrapper.get('.notice').text()).toContain('agent-a@smail.example')
    expect(wrapper.get('.pagination').text()).toBe('1–1 / 1')

    fail = false
    await wrapper.get('[aria-label="刷新列表"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('.notice').exists()).toBe(false)
    expect(wrapper.get('.pagination').text()).toBe('1–20 / 22')
  })

  it('loads a single account folder and opens its thread with the account scope', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [agent(10, 'agent-a@smail.example')]
    })
    const sentMail = mail({
      itemId: 50,
      mailId: 50,
      folder: 'SENT',
      subject: '已发送的回复',
      receivedAt: '2026-12-09T15:00:00'
    })
    mocks.listAccountMailbox.mockImplementation((_accountId: number, folder: string) =>
      folder === 'SENT'
        ? Promise.resolve(pageOf([sentMail], 1, 1, 20))
        : Promise.resolve(pageOf([mail({ itemId: 1 })]))
    )

    const wrapper = mountPage()
    await flushPromises()

    const sentFolder = wrapper.find('button[data-account-id="10"][data-folder="SENT"]')
    expect(sentFolder.exists()).toBe(true)
    await sentFolder.trigger('click')
    await flushPromises()

    expect(mocks.listAccountMailbox).toHaveBeenCalledWith(10, 'SENT', 1, 20)
    expect(wrapper.text()).toContain('已发送的回复')
    expect(sentFolder.classes()).toContain('active')

    await wrapper.find('.mail-row[data-item-id="50"]').trigger('click')

    const thread = wrapper.find('.agent-thread')
    expect(thread.attributes('data-item-id')).toBe('50')
    expect(thread.attributes('data-account-id')).toBe('10')
    expect(thread.text()).toContain('agent-a@smail.example')
  })

  it('shows the empty state and asks the host to open mailbox settings', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [
        {
          accountId: 12,
          email: 'human@qq.com',
          provider: 'IMAP',
          displayName: 'QQ 邮箱',
          connected: true,
          status: 'ACTIVE',
          unreadCount: 0,
          folders: folders(0)
        }
      ]
    })

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('还没有 Agent 邮箱')
    expect(wrapper.text()).toContain('去设置创建 Agent 邮箱')
    expect(mocks.listAccountMailbox).not.toHaveBeenCalled()

    await wrapper.find('[data-action="create-agent-mailbox"]').trigger('click')
    expect(wrapper.emitted('openSettings')).toEqual([[]])
  })
})

describe('mergeInboxPages', () => {
  it('sorts the merged rows by receivedAt desc and keeps the source address', () => {
    const merged = mergeInboxPages([
      {
        account: agent(10, 'agent-a@smail.example'),
        items: [
          mail({ itemId: 1, receivedAt: '2026-12-09T09:00:00' }),
          mail({ itemId: 2, receivedAt: '2026-12-09T11:00:00' })
        ]
      },
      {
        account: agent(11, 'agent-b@smail.example'),
        items: [
          mail({
            itemId: 3,
            receivedAt: '2026-12-09T10:00:00',
            accountId: 11,
            accountEmail: 'agent-b@smail.example'
          })
        ]
      }
    ])

    expect(merged.map(item => item.itemId)).toEqual([2, 3, 1])
    expect(merged[1].accountEmail).toBe('agent-b@smail.example')
  })
})
