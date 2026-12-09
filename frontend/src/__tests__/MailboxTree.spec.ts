import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MailboxTree from '../components/MailboxTree.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount } from '../types/mail'

vi.mock('../api/client', () => ({}))

const account: MailAccount = {
  id: 7,
  provider: 'QQ',
  email: 'writer@qq.com',
  connected: true,
  lastSyncedAt: '2026-12-07T08:00:00',
  syncError: null
}

const secondAccount: MailAccount = {
  id: 8,
  provider: 'GMAIL',
  email: 'owner@gmail.com',
  connected: true,
  lastSyncedAt: '2026-12-07T08:00:00',
  syncError: null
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

  it('renders an account with standard folders and emits the selected scope', async () => {
    const wrapper = mount(MailboxTree, {
      props: {
        accounts: [account],
        selectedAccountId: 7,
        selectedFolder: 'INBOX'
      }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('writer@qq.com')
    const inbox = wrapper.findAll('button.folder-row').find(button => button.text().includes('收件箱'))!
    expect(inbox.classes()).toContain('active')

    const sent = wrapper.findAll('button.folder-row').find(button => button.text().includes('已发送'))!
    await sent.trigger('click')

    expect(wrapper.emitted('selectFolder')).toEqual([[7, 'SENT']])

    await wrapper.find('button[aria-label="搜索邮件"]').trigger('click')
    expect(wrapper.emitted('searchClick')).toEqual([[]])
    await wrapper.findAll('button.footer-action').find(button => button.text().includes('本地草稿'))!.trigger('click')
    expect(wrapper.emitted('draftClick')).toEqual([[]])
  })

  it('remembers a collapsed unselected account across mounts', async () => {
    const first = mount(MailboxTree, {
      props: { accounts: [account, secondAccount], selectedAccountId: 7, selectedFolder: 'INBOX' }
    })
    await flushPromises()
    const secondToggle = () => first.findAll('button.account-toggle')[1]
    await secondToggle().trigger('click')
    expect(first.findAll('button.folder-row').length).toBe(12)
    await secondToggle().trigger('click')
    expect(first.findAll('button.folder-row').length).toBe(6)

    const second = mount(MailboxTree, {
      props: { accounts: [account, secondAccount], selectedAccountId: 7, selectedFolder: 'INBOX' }
    })
    await flushPromises()
    expect(second.findAll('button.folder-row').length).toBe(6)
  })

  it('expands and persists the selected account over saved collapse state', async () => {
    storage.set('smartmail_mailbox_tree_1', JSON.stringify([8]))
    const wrapper = mount(MailboxTree, {
      props: { accounts: [account, secondAccount], selectedAccountId: 7, selectedFolder: 'INBOX' }
    })
    await flushPromises()

    expect(wrapper.findAll('button.folder-row').length).toBe(12)
    expect(JSON.parse(storage.get('smartmail_mailbox_tree_1')!)).toEqual([8, 7])
  })
})
