import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AgentMailPage from '../pages/AgentMailPage.vue'
import type { MailboxItem, MailboxTreeAccount, MailboxTreeFolder } from '../types/mail'

const mocks = vi.hoisted(() => ({
  getMailboxTree: vi.fn(),
  listAgentInbox: vi.fn(),
  listAccountMailbox: vi.fn()
}))

vi.mock('../api/client', () => ({
  getMailboxTree: mocks.getMailboxTree,
  listAgentInbox: mocks.listAgentInbox,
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
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((done, fail) => {
    resolve = done
    reject = fail
  })
  return { promise, resolve, reject }
}

const mountedRows = (wrapper: ReturnType<typeof mountPage>) =>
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
    mocks.listAgentInbox.mockReset()
    mocks.listAccountMailbox.mockReset()
  })

  it('loads the All view from one server aggregate and keeps only NATIVE accounts', async () => {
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
    mocks.listAgentInbox.mockResolvedValue(pageOf([
      mail({
        itemId: 3,
        mailId: 3,
        subject: 'B 最新',
        receivedAt: '2026-12-09T13:00:00',
        accountId: 11,
        accountEmail: 'agent-b@smail.example'
      }),
      mail({ itemId: 2, mailId: 2, subject: 'A 较晚', receivedAt: '2026-12-09T12:00:00' }),
      mail({ itemId: 1, mailId: 1, subject: 'A 较早', receivedAt: '2026-12-09T10:00:00' })
    ], 3))

    const wrapper = mountPage()
    await flushPromises()

    expect(mocks.listAgentInbox).toHaveBeenCalledTimes(1)
    expect(mocks.listAgentInbox).toHaveBeenCalledWith(1, 20)
    expect(mocks.listAccountMailbox).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('agent-a@smail.example')
    expect(wrapper.text()).toContain('agent-b@smail.example')
    expect(wrapper.text()).not.toContain('human@qq.com')
    expect(wrapper.text()).not.toContain('human@gmail.com')
    expect(mountedRows(wrapper)).toEqual([3, 2, 1])
    expect(wrapper.findAll('.all-row')[0].classes()).toContain('active')
    expect(wrapper.get('.pagination').text()).toBe('1–3 / 3')

    await wrapper.get('.mail-row[data-item-id="3"]').trigger('click')
    const thread = wrapper.get('.agent-thread')
    expect(thread.attributes('data-account-id')).toBe('11')
    expect(thread.text()).toContain('agent-b@smail.example')
  })

  it('pages a multi-address result through the server without scanning each address', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [agent(10, 'agent-a@smail.example'), agent(11, 'agent-b@smail.example')]
    })
    const records = (firstId: number, count: number) =>
      Array.from({ length: count }, (_, index) => {
        const itemId = firstId - index
        const onBeta = itemId % 2 === 0
        return mail({
          itemId,
          accountId: onBeta ? 11 : 10,
          accountEmail: onBeta ? 'agent-b@smail.example' : 'agent-a@smail.example',
          receivedAt: new Date(Date.UTC(2026, 11, 9, 0, itemId)).toISOString()
        })
      })
    mocks.listAgentInbox.mockImplementation(async (page: number) => {
      if (page === 1) return pageOf(records(45, 20), 45, 1, 20)
      if (page === 2) return pageOf(records(25, 20), 45, 2, 20)
      return pageOf(records(5, 5), 45, 3, 20)
    })

    const wrapper = mountPage()
    await flushPromises()

    expect(mountedRows(wrapper)).toEqual(records(45, 20).map(item => item.itemId))
    expect(wrapper.get('.pagination').text()).toBe('1–20 / 45')
    expect(mocks.listAccountMailbox).not.toHaveBeenCalled()

    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(mocks.listAgentInbox).toHaveBeenCalledWith(2, 20)
    expect(mountedRows(wrapper)).toEqual(records(25, 20).map(item => item.itemId))
    expect(wrapper.get('.pagination').text()).toBe('21–40 / 45')

    await wrapper.get('[aria-label="下一页"]').trigger('click')
    await flushPromises()
    expect(mocks.listAgentInbox).toHaveBeenCalledWith(3, 20)
    expect(mountedRows(wrapper)).toEqual([5, 4, 3, 2, 1])
    expect(wrapper.get('.pagination').text()).toBe('41–45 / 45')
    expect(wrapper.get('[aria-label="下一页"]').attributes('disabled')).toBeDefined()

    await wrapper.get('[aria-label="上一页"]').trigger('click')
    await flushPromises()
    expect(mocks.listAgentInbox).toHaveBeenLastCalledWith(2, 20)
    expect(wrapper.get('.pagination').text()).toBe('21–40 / 45')
    expect(mocks.listAccountMailbox).not.toHaveBeenCalled()
  })

  it('discards a late All response after the user changes scope', async () => {
    const staleAll = deferred<ReturnType<typeof pageOf>>()
    mocks.getMailboxTree.mockResolvedValue({ accounts: [agent(10, 'agent-a@smail.example')] })
    mocks.listAgentInbox.mockReturnValue(staleAll.promise)
    mocks.listAccountMailbox.mockResolvedValue(pageOf([
      mail({ itemId: 99, mailId: 99, folder: 'SENT', subject: '已发送的回复' })
    ]))

    const wrapper = mountPage()
    await flushPromises()
    expect(mocks.listAgentInbox).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-account-id="10"][data-folder="SENT"]').trigger('click')
    await flushPromises()
    expect(mocks.listAccountMailbox).toHaveBeenCalledWith(10, 'SENT', 1, 20)
    expect(mountedRows(wrapper)).toEqual([99])

    staleAll.resolve(pageOf([mail({ itemId: 1, subject: '迟到的 All 结果' })]))
    await flushPromises()
    expect(mountedRows(wrapper)).toEqual([99])
    expect(wrapper.text()).not.toContain('迟到的 All 结果')
  })

  it('keeps the newest refresh when an earlier tree request finishes late', async () => {
    const oldTree = deferred<{ accounts: MailboxTreeAccount[] }>()
    const newTree = deferred<{ accounts: MailboxTreeAccount[] }>()
    const account = agent(10, 'agent-a@smail.example')
    mocks.getMailboxTree
      .mockResolvedValueOnce({ accounts: [account] })
      .mockReturnValueOnce(oldTree.promise)
      .mockReturnValueOnce(newTree.promise)
    mocks.listAgentInbox.mockResolvedValue(pageOf([
      mail({ itemId: 7, subject: '最新刷新' })
    ]))

    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.get('.agent-sidebar [aria-label="刷新 Agent 地址"]')
    await refresh.trigger('click')
    await refresh.trigger('click')
    newTree.resolve({ accounts: [account] })
    await flushPromises()
    expect(mountedRows(wrapper)).toEqual([7])

    oldTree.resolve({ accounts: [agent(11, 'stale@smail.example')] })
    await flushPromises()
    expect(mountedRows(wrapper)).toEqual([7])
    expect(wrapper.text()).not.toContain('stale@smail.example')
    expect(mocks.listAgentInbox).toHaveBeenCalledTimes(2)
  })

  it('shows the aggregate error and recovers on retry', async () => {
    mocks.getMailboxTree.mockResolvedValue({ accounts: [agent(10, 'agent-a@smail.example')] })
    mocks.listAgentInbox
      .mockRejectedValueOnce(new Error('network error'))
      .mockResolvedValueOnce(pageOf([mail({ itemId: 5, subject: '重试成功' })]))

    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.get('.state.error').text()).toContain('network error')
    expect(mocks.listAgentInbox).toHaveBeenCalledTimes(1)

    await wrapper.get('.state.error button').trigger('click')
    await flushPromises()
    expect(mountedRows(wrapper)).toEqual([5])
    expect(wrapper.text()).toContain('重试成功')
    expect(mocks.listAgentInbox).toHaveBeenCalledTimes(2)
  })

  it('loads a single account folder and opens its thread with the account scope', async () => {
    mocks.getMailboxTree.mockResolvedValue({
      accounts: [agent(10, 'agent-a@smail.example')]
    })
    mocks.listAgentInbox.mockResolvedValue(pageOf([mail({ itemId: 1 })]))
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
    expect(mocks.listAgentInbox).not.toHaveBeenCalled()
    expect(mocks.listAccountMailbox).not.toHaveBeenCalled()

    await wrapper.find('[data-action="create-agent-mailbox"]').trigger('click')
    expect(wrapper.emitted('openSettings')).toEqual([[]])
  })
})
