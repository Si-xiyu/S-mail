import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import MailDetailDrawer from '../components/MailDetailDrawer.vue'
import MailList from '../components/MailList.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailDetail, MailboxItem } from '../types/mail'

vi.mock('../api/client', () => ({
  listMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 0,
    newMailCount: 0,
    inboxCount: 0,
    junkCount: 0,
    unreadByLabel: {},
    cursor: 'cursor'
  }),
  markMailRead: vi.fn().mockResolvedValue(undefined),
  starMail: vi.fn().mockResolvedValue(undefined),
  aiPreSendCheck: vi.fn()
}))

const detailFor = (itemId: number, subject: string): MailDetail => ({
  itemId,
  mailId: itemId + 80,
  messageNo: `msg-${itemId}`,
  senderEmail: 'alice@example.com',
  replyTo: 'alice@example.com',
  subject,
  contentText: `${subject}正文`,
  contentHtml: null,
  folder: 'INBOX',
  read: true,
  starred: false,
  priority: 'NORMAL',
  sentAt: '2026-12-07T08:00:00',
  recipients: ['writer@qq.com'],
  attachments: [],
  aiResults: [],
  accountId: 7,
  accountEmail: 'writer@qq.com'
})

const item = (overrides: Partial<MailboxItem> = {}): MailboxItem => ({
  itemId: 21,
  mailId: 101,
  senderEmail: 'alice@example.com',
  subject: '项目进度',
  preview: '本周进度如下',
  folder: 'INBOX',
  read: true,
  starred: false,
  priority: 'NORMAL',
  hasAttachment: true,
  receivedAt: '2026-12-07T08:00:00',
  accountId: 7,
  accountEmail: 'writer@qq.com',
  ...overrides
})

describe('workspace cross-account regression', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    const store = useMailStore()
    store.user = { id: '7', email: 'owner@smartmail.local', name: 'Owner' }
    store.mailAccounts = [{
      id: 7,
      provider: 'QQ',
      email: 'writer@qq.com',
      connected: true,
      lastSyncedAt: '2026-12-07T08:00:00',
      syncError: null
    }]
    store.currentLabel = 'INBOX'
    store.inboxAccountId = 7
    store.mailboxItems = [item()]
    store.total = 45
    store.page = 1
    store.pageSize = 20
  })

  it('keeps the account source and attachment mark while paging a scoped inbox', async () => {
    vi.mocked(apiClient.listWorkspaceMailItems).mockResolvedValue({
      records: [item({ itemId: 22, mailId: 102 })],
      total: 45,
      page: 2,
      pageSize: 20
    })

    const wrapper = mount(MailList, { props: { selectedItemId: 21 } })
    await flushPromises()

    expect(wrapper.text()).toContain('writer@qq.com')
    expect(wrapper.find('.attachment-icon').exists()).toBe(true)
    expect(wrapper.find('.mail-row').classes()).toContain('selected')
    expect(wrapper.find('select[aria-label="按邮箱账号筛选收件箱"]').exists()).toBe(false)

    await wrapper.find('button[aria-label="下一页"]').trigger('click')
    await flushPromises()

    expect(apiClient.listWorkspaceMailItems).toHaveBeenLastCalledWith(
      'inbox', undefined, undefined, 2, 20, 7
    )
  })

  it('carries the item account through the list selection event', async () => {
    const store = useMailStore()
    store.mailboxItems = [item({ accountId: 8, accountEmail: 'other@example.com' })]
    const wrapper = mount(MailList)
    await flushPromises()

    await wrapper.find('.mail-row').trigger('click')

    expect(wrapper.emitted('selectMail')).toEqual([[21, 8]])
  })

  it('replies with the account that received the original mail', async () => {
    const store = useMailStore()
    const detail: MailDetail = {
      itemId: 21,
      mailId: 101,
      messageNo: 'msg-101',
      senderEmail: 'alice@example.com',
      replyTo: 'alice@example.com',
      subject: '项目进度',
      contentText: '本周进度如下',
      contentHtml: null,
      folder: 'INBOX',
      read: true,
      starred: false,
      priority: 'NORMAL',
      sentAt: '2026-12-07T08:00:00',
      recipients: ['writer@qq.com'],
      attachments: [],
      aiResults: [],
      accountId: 7,
      accountEmail: 'writer@qq.com'
    }
    vi.spyOn(store, 'getMailDetailByItem').mockResolvedValue(detail)
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])
    const sendMessage = vi.spyOn(store, 'sendMessage').mockResolvedValue({
      mailId: 300,
      messageNo: 'msg-300',
      delivery: { delivered: ['alice@example.com'], failed: [], submitted: [] }
    })
    store.userSettings.preSendCheckEnabled = false

    const wrapper = mount(MailDetailDrawer, { props: { itemId: 21 } })
    await flushPromises()

    await wrapper.findAll('.reply-actions button').find(button => button.text() === '回复')!.trigger('click')
    await wrapper.find('input[placeholder="收件人，多个地址用逗号分隔"]').setValue('alice@example.com')
    await wrapper.find('textarea[placeholder="撰写回复"]').setValue('收到，稍后回复。')
    await wrapper.findAll('.reply-panel button').find(button => button.text() === '发送')!.trigger('click')
    await flushPromises()

    expect(sendMessage).toHaveBeenCalledWith(expect.objectContaining({
      accountId: 7,
      to: ['alice@example.com'],
      contentText: '收到，稍后回复。',
      parentMailId: 101
    }))
  })

  it('clears stale detail and shows a retryable local error', async () => {
    const store = useMailStore()
    const detail = detailFor(21, '恢复成功')
    vi.spyOn(store, 'getMailDetailByItem')
      .mockRejectedValueOnce(new Error('邮件服务暂不可用'))
      .mockResolvedValue(detail)
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])

    const wrapper = mount(MailDetailDrawer, { props: { itemId: 21, accountId: 7, embedded: true } })
    await flushPromises()

    expect(wrapper.find('.error-detail').text()).toContain('邮件服务暂不可用')
    expect(wrapper.find('.drawer-content').exists()).toBe(false)
    expect(store.error).toBeNull()
    expect(store.isLoading).toBe(false)

    await wrapper.find('.error-detail button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.error-detail').exists()).toBe(false)
    expect(wrapper.find('h1').text()).toBe('恢复成功')
    expect(store.getMailDetailByItem).toHaveBeenLastCalledWith(21, true, 7)
  })

  it('ignores a stale detail response after switching mails', async () => {
    const store = useMailStore()
    let resolveFirst!: (value: MailDetail) => void
    let resolveSecond!: (value: MailDetail) => void
    vi.spyOn(store, 'getMailDetailByItem')
      .mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve }))
      .mockImplementationOnce(() => new Promise(resolve => { resolveSecond = resolve }))
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])

    const wrapper = mount(MailDetailDrawer, { props: { itemId: 21, accountId: 7, embedded: true } })
    await flushPromises()
    await wrapper.setProps({ itemId: 22 })
    await flushPromises()

    resolveSecond(detailFor(22, '第二封'))
    await flushPromises()
    resolveFirst(detailFor(21, '第一封'))
    await flushPromises()

    expect(wrapper.find('h1').text()).toBe('第二封')
    expect(store.currentAccountId).not.toBe(7)
  })

  it('ignores a late failure from mail A after mail B is open', async () => {
    const store = useMailStore()
    store.mailboxItems = [item()]
    store.error = '列表请求错误'
    let rejectFirst!: (reason?: unknown) => void
    let resolveSecond!: (value: MailDetail) => void
    vi.spyOn(store, 'getMailDetailByItem')
      .mockImplementationOnce(() => new Promise((_, reject) => { rejectFirst = reject }))
      .mockImplementationOnce(() => new Promise(resolve => { resolveSecond = resolve }))
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])

    const wrapper = mount(MailDetailDrawer, { props: { itemId: 21, accountId: 7, embedded: true } })
    await flushPromises()
    await wrapper.setProps({ itemId: 22 })
    await flushPromises()

    resolveSecond(detailFor(22, '第二封'))
    await flushPromises()
    rejectFirst(new Error('A 请求失败'))
    await flushPromises()

    expect(wrapper.find('h1').text()).toBe('第二封')
    expect(wrapper.find('.error-detail').exists()).toBe(false)
    expect(store.error).toBe('列表请求错误')
    expect(store.isLoading).toBe(false)
    expect(store.mailboxItems).toHaveLength(1)
  })

  it('keeps embedded detail header and actions bounded within the embedded panel', async () => {
    const store = useMailStore()
    vi.spyOn(store, 'getMailDetailByItem').mockResolvedValue(detailFor(21, '嵌入式布局测试'))
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])

    const wrapper = mount(MailDetailDrawer, { props: { itemId: 21, accountId: 7, embedded: true } })
    await flushPromises()

    const panel = wrapper.find('.detail-embed > aside.drawer-panel.embed-panel')
    expect(panel.exists()).toBe(true)
    expect(panel.find('.drawer-header .header-actions').exists()).toBe(true)
    const deleteButton = panel.find('.drawer-header .header-actions .danger-btn')
    expect(deleteButton.exists()).toBe(true)
    expect(deleteButton.text()).toBe('删除')

    const fsModule: string = 'node:fs'
    const { existsSync, readFileSync } = (await import(/* @vite-ignore */ fsModule)) as {
      existsSync: (file: string) => boolean
      readFileSync: (file: string, encoding: string) => string
    }
    const drawerPath = existsSync('src/components/MailDetailDrawer.vue')
      ? 'src/components/MailDetailDrawer.vue'
      : 'frontend/src/components/MailDetailDrawer.vue'
    const drawerSource = readFileSync(drawerPath, 'utf8')
    const baseRuleIndex = drawerSource.indexOf('.drawer-panel {')
    const embedRuleIndex = drawerSource.indexOf('.drawer-panel.embed-panel {')
    expect(baseRuleIndex).toBeGreaterThan(-1)
    expect(embedRuleIndex).toBeGreaterThan(baseRuleIndex)
    expect(drawerSource.slice(embedRuleIndex, embedRuleIndex + 160)).toContain('width: 100%;')
  })

  it('emits selectMail without duplicate markRead from MailList and preserves list state when drawer markRead fails', async () => {
    const store = useMailStore()
    store.mailboxItems = [item({ itemId: 21, read: false })]
    store.error = null

    const listWrapper = mount(MailList)
    await flushPromises()
    await listWrapper.find('.mail-row').trigger('click')
    await flushPromises()

    expect(listWrapper.emitted('selectMail')).toEqual([[21, 7]])
    expect(apiClient.markMailRead).not.toHaveBeenCalled()

    vi.mocked(apiClient.markMailRead).mockRejectedValueOnce(new Error('邮箱账号已断开'))
    vi.spyOn(store, 'getMailDetailByItem').mockResolvedValue({ ...detailFor(21, '未读邮件'), read: false })
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])

    const drawerWrapper = mount(MailDetailDrawer, { props: { itemId: 21, accountId: 7, embedded: true } })
    await flushPromises()

    expect(apiClient.markMailRead).toHaveBeenCalledTimes(1)
    expect(drawerWrapper.find('h1').text()).toBe('未读邮件')
    expect(store.error).toBeNull()
    expect(listWrapper.find('.error-state').exists()).toBe(false)
    expect(listWrapper.find('.mail-row').exists()).toBe(true)
  })

  it('keeps the star button in sync when the store mutates the shared detail cache', async () => {
    const store = useMailStore()
    const detail = detailFor(21, '星标同步')
    vi.spyOn(store, 'getMailDetailByItem').mockResolvedValue(detail)
    vi.spyOn(store, 'getWorkspaceDetail').mockResolvedValue(null)
    vi.spyOn(store, 'getMailThread').mockResolvedValue([])
    // 缓存与详情组件共享同一个对象：store 先写缓存，组件不能再按旧值取反。
    store.mailDetailCache.set(21, detail)

    const wrapper = mount(MailDetailDrawer, { props: { itemId: 21, accountId: 7, embedded: true } })
    await flushPromises()

    const header = () => wrapper.find('.drawer-header')
    await header().findAll('button').find(button => button.text().includes('标星'))!.trigger('click')
    await flushPromises()

    expect(apiClient.starMail).toHaveBeenCalledWith(21, true)
    expect(header().text()).toContain('已标星')

    await header().findAll('button').find(button => button.text().includes('已标星'))!.trigger('click')
    await flushPromises()

    expect(apiClient.starMail).toHaveBeenLastCalledWith(21, false)
    expect(header().text()).not.toContain('已标星')
  })
})
