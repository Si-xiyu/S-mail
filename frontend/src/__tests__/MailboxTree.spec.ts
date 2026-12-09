import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MailboxTree from '../components/MailboxTree.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailboxTreeAccount, MailboxTreeFolder } from '../types/mail'

vi.mock('../api/client', () => ({}))

const standardFolders = (): MailboxTreeFolder[] => [
  { key: 'INBOX', label: '收件箱', kind: 'standard', count: 42, unreadCount: 3 },
  { key: 'DRAFTS', label: '草稿', kind: 'standard', count: 1, unreadCount: 0 },
  { key: 'SENT', label: '已发送', kind: 'standard', count: 8, unreadCount: 0 },
  { key: 'TRASH', label: '已删除', kind: 'standard', count: 0, unreadCount: 0 },
  { key: 'JUNK', label: '垃圾邮件', kind: 'standard', count: 2, unreadCount: 2 },
  { key: 'ARCHIVE', label: '存档', kind: 'standard', count: 0, unreadCount: 0 }
]

const treeAccount = (overrides: Partial<MailboxTreeAccount> = {}): MailboxTreeAccount => ({
  accountId: 7,
  email: 'writer@qq.com',
  provider: 'IMAP',
  displayName: 'QQ 邮箱',
  connected: true,
  status: 'ACTIVE',
  unreadCount: 5,
  folders: standardFolders(),
  ...overrides
})

const secondAccount: MailboxTreeAccount = {
  accountId: 8,
  email: 'owner@gmail.com',
  provider: 'GMAIL',
  displayName: 'Gmail',
  connected: true,
  status: 'ACTIVE',
  unreadCount: 0,
  folders: standardFolders()
}

const storage = new Map<string, string>()

describe('MailboxTree', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    storage.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => storage.set(key, value),
      removeItem: (key: string) => storage.delete(key),
      clear: () => storage.clear()
    })
    useMailStore().user = { id: '1', email: 'owner@smartmail.local', name: 'Owner' }
  })

  afterEach(() => vi.unstubAllGlobals())

  it('renders an account with API folders, unread counts and the selected scope', async () => {
    storage.set('smartmail_mailbox_tree_1', JSON.stringify([7]))
    const wrapper = mount(MailboxTree, {
      props: {
        tree: [treeAccount()],
        selectedAccountId: 7,
        selectedFolder: 'INBOX'
      }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('writer@qq.com')
    expect(wrapper.find('.account-unread').text()).toBe('5')

    const inbox = wrapper.findAll('button.folder-row').find(button => button.text().includes('收件箱'))!
    expect(inbox.classes()).toContain('active')
    expect(inbox.find('.unread-count').text()).toBe('3')

    const sent = wrapper.findAll('button.folder-row').find(button => button.text().includes('已发送'))!
    await sent.trigger('click')

    expect(wrapper.emitted('selectFolder')).toEqual([[7, 'SENT']])

    await wrapper.find('button.account-select').trigger('click')
    expect(wrapper.emitted('selectAccount')).toEqual([[7]])

    await wrapper.find('button[aria-label="搜索邮件"]').trigger('click')
    expect(wrapper.emitted('searchClick')).toEqual([[]])
    await wrapper.findAll('button.footer-action').find(button => button.text().includes('本地草稿'))!.trigger('click')
    expect(wrapper.emitted('draftClick')).toEqual([[]])
  })

  it('renders non-standard folders under an expandable group and emits their raw key', async () => {
    storage.set('smartmail_mailbox_tree_1', JSON.stringify([7]))
    const otherFolder: MailboxTreeFolder = {
      key: 'QQ邮件订阅',
      label: 'QQ邮件订阅',
      kind: 'other',
      count: 2,
      unreadCount: 1
    }
    const wrapper = mount(MailboxTree, {
      props: {
        tree: [treeAccount({ folders: [...standardFolders(), otherFolder] })],
        selectedAccountId: 7,
        selectedFolder: 'QQ邮件订阅'
      }
    })
    await flushPromises()

    expect(wrapper.findAll('button.folder-row')).toHaveLength(7)
    const otherRow = () =>
      wrapper.findAll('button.folder-row').find(button => button.text().includes('QQ邮件订阅'))!
    expect(otherRow().classes()).toContain('active')
    expect(otherRow().find('.unread-count').text()).toBe('1')

    await wrapper.find('button.other-toggle').trigger('click')
    expect(wrapper.findAll('button.folder-row')).toHaveLength(6)
    await wrapper.find('button.other-toggle').trigger('click')
    await otherRow().trigger('click')
    expect(wrapper.emitted('selectFolder')).toEqual([[7, 'QQ邮件订阅']])
  })

  it('remembers a collapsed unselected account across mounts', async () => {
    const first = mount(MailboxTree, {
      props: { tree: [treeAccount(), secondAccount], selectedAccountId: 7, selectedFolder: 'INBOX' }
    })
    await flushPromises()
    const secondToggle = () => first.findAll('button.account-toggle')[1]
    expect(first.findAll('button.folder-row').length).toBe(6)
    await secondToggle().trigger('click')
    expect(first.findAll('button.folder-row').length).toBe(12)
    await secondToggle().trigger('click')
    expect(first.findAll('button.folder-row').length).toBe(6)

    const second = mount(MailboxTree, {
      props: { tree: [treeAccount(), secondAccount], selectedAccountId: 7, selectedFolder: 'INBOX' }
    })
    await flushPromises()
    expect(second.findAll('button.folder-row').length).toBe(6)
  })

  it('expands and persists the selected account over saved collapse state', async () => {
    storage.set('smartmail_mailbox_tree_1', JSON.stringify([8]))
    const wrapper = mount(MailboxTree, {
      props: { tree: [treeAccount(), secondAccount], selectedAccountId: 7, selectedFolder: 'INBOX' }
    })
    await flushPromises()

    expect(wrapper.findAll('button.folder-row').length).toBe(12)
    expect(JSON.parse(storage.get('smartmail_mailbox_tree_1')!)).toEqual([8, 7])
  })

  it('shows an empty guide when no mailbox is connected', async () => {
    const wrapper = mount(MailboxTree, {
      props: { tree: [], selectedAccountId: null, selectedFolder: 'INBOX' }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('还没有连接邮箱。')
    await wrapper.find('.tree-empty button').trigger('click')
    expect(wrapper.emitted('accountsClick')).toEqual([[]])
  })
})
