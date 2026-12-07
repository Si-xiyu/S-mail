import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import MailAccountsDialog from '../components/MailAccountsDialog.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount } from '../types/mail'

vi.mock('../api/client', () => ({
  listMailAccounts: vi.fn(),
  beginGmailAuthorization: vi.fn(),
  connectMailAccount: vi.fn(),
  testImapSmtpConnection: vi.fn(),
  syncMailAccount: vi.fn(),
  disconnectMailAccount: vi.fn(),
  listMailbox: vi.fn(),
  listWorkspaceMailItems: vi.fn(),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 0,
    newMailCount: 0,
    inboxCount: 0,
    junkCount: 0,
    unreadByLabel: {},
    cursor: 'cursor'
  })
}))

const account = (overrides: Partial<MailAccount> = {}): MailAccount => ({
  id: 1,
  provider: 'QQ',
  email: 'writer@qq.com',
  connected: true,
  lastSyncedAt: '2026-12-07T08:00:00',
  syncError: null,
  ...overrides
})

const mountDialog = () => mount(MailAccountsDialog, {
  props: { modelValue: true },
  global: {
    stubs: {
      'el-dialog': { template: '<div class="dialog-stub"><slot /></div>' },
      'el-button': { template: '<button type="button"><slot /></button>' }
    }
  }
})

const buttonByText = (wrapper: ReturnType<typeof mountDialog>, text: string) =>
  wrapper.findAll('button').find(button => button.text().includes(text))!

describe('MailAccountsDialog', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    const store = useMailStore()
    store.user = { id: '7', email: 'owner@smartmail.local', name: 'Owner' }
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue([
      account(),
      account({ id: 2, provider: 'GMAIL', email: 'owner@gmail.com', lastSyncedAt: null })
    ])
  })

  it('lists connected mailboxes with provider source and sync feedback', async () => {
    vi.mocked(apiClient.syncMailAccount).mockResolvedValue({ imported: 3 })

    const wrapper = mountDialog()
    await flushPromises()

    expect(wrapper.text()).toContain('writer@qq.com')
    expect(wrapper.text()).toContain('QQ 邮箱')
    expect(wrapper.text()).toContain('owner@gmail.com')
    expect(wrapper.text()).toContain('Gmail')

    await buttonByText(wrapper, '同步').trigger('click')
    await flushPromises()

    expect(apiClient.syncMailAccount).toHaveBeenCalledWith(1)
    expect(wrapper.text()).toContain('同步完成，导入 3 封邮件')
  })

  it('tests a custom IMAP/SMTP configuration before connecting', async () => {
    vi.mocked(apiClient.testImapSmtpConnection).mockResolvedValue({
      ok: true,
      imapOk: true,
      imapMessage: 'IMAP 登录成功',
      smtpOk: true,
      smtpMessage: 'SMTP 登录成功',
      resolvedPreset: 'CUSTOM',
      imapHost: 'imap.example.com',
      imapPort: 993,
      smtpHost: 'smtp.example.com',
      smtpPort: 465,
      discoveredFolders: ['INBOX', 'Sent']
    })
    vi.mocked(apiClient.connectMailAccount).mockResolvedValue(undefined)

    const wrapper = mountDialog()
    await flushPromises()

    await buttonByText(wrapper, '自定义 IMAP / SMTP').trigger('click')
    await wrapper.find('input[type="email"]').setValue('agent@example.com')
    await wrapper.find('input[type="password"]').setValue('secret-code')
    await wrapper.find('input[placeholder="imap.example.com"]').setValue('imap.example.com')
    await wrapper.find('input[placeholder="smtp.example.com"]').setValue('smtp.example.com')

    await buttonByText(wrapper, '测试连接').trigger('click')
    await flushPromises()

    expect(apiClient.testImapSmtpConnection).toHaveBeenCalledWith(expect.objectContaining({
      email: 'agent@example.com',
      secret: 'secret-code',
      preset: 'CUSTOM',
      imapHost: 'imap.example.com',
      imapPort: 993,
      imapSecurity: 'SSL',
      smtpHost: 'smtp.example.com',
      smtpPort: 465,
      smtpSecurity: 'SSL'
    }))
    expect(wrapper.text()).toContain('IMAP 登录成功')
    expect(wrapper.text()).toContain('发现文件夹')

    await buttonByText(wrapper, '连接并同步').trigger('click')
    await flushPromises()

    expect(apiClient.connectMailAccount).toHaveBeenCalledWith(expect.objectContaining({
      provider: 'IMAP_SMTP',
      preset: 'CUSTOM',
      email: 'agent@example.com',
      imapHost: 'imap.example.com',
      smtpHost: 'smtp.example.com'
    }))
  })

  it('keeps the QQ preset on the existing provider contract', async () => {
    vi.mocked(apiClient.connectMailAccount).mockResolvedValue(undefined)

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[type="email"]').setValue('writer@qq.com')
    await wrapper.find('input[type="password"]').setValue('qq-auth-code')
    await buttonByText(wrapper, '连接并同步').trigger('click')
    await flushPromises()

    expect(apiClient.connectMailAccount).toHaveBeenCalledWith(expect.objectContaining({
      provider: 'QQ',
      preset: 'QQ',
      email: 'writer@qq.com',
      secret: 'qq-auth-code',
      imapHost: 'imap.qq.com',
      smtpHost: 'smtp.qq.com'
    }))
  })
})
