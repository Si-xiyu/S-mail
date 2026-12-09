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

const mountDialog = (gmailResult?: 'connected' | 'failed') => mount(MailAccountsDialog, {
  props: { modelValue: true, gmailResult },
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

  it('shows the Gmail callback result alongside the refreshed account list', async () => {
    const wrapper = mountDialog('connected')
    await flushPromises()

    expect(apiClient.listMailAccounts).toHaveBeenCalled()
    expect(wrapper.get('.connect-section [role="status"]').text()).toBe('Gmail 已连接')
    expect(wrapper.text()).toContain('owner@gmail.com')
  })

  it('lets the user retry after a failed callback and keeps authorization errors private', async () => {
    vi.mocked(apiClient.beginGmailAuthorization)
      .mockRejectedValueOnce(new Error('fixture-private-response'))
      .mockResolvedValueOnce('https://example.test/?code=fixture-private-code')
    const wrapper = mountDialog('failed')
    await flushPromises()

    expect(wrapper.get('.connect-section [role="alert"]').text()).toContain('Gmail 授权未完成')
    await buttonByText(wrapper, '重新连接 Gmail').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('gmailStart')).toHaveLength(1)
    await wrapper.setProps({ gmailResult: undefined })
    expect(wrapper.get('.connect-section [role="alert"]').text()).toContain('请重试')
    expect(wrapper.text()).not.toContain('fixture-private-response')
    expect(buttonByText(wrapper, '重新连接 Gmail').attributes('disabled')).toBeUndefined()

    await buttonByText(wrapper, '重新连接 Gmail').trigger('click')
    await flushPromises()
    expect(apiClient.beginGmailAuthorization).toHaveBeenCalledTimes(2)
    expect(wrapper.get('.connect-section [role="alert"]').text()).toContain('请重试')
    expect(wrapper.text()).not.toContain('fixture-private-code')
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
      preset: 'CUSTOM',
      imapHost: 'imap.example.com',
      imapPort: 993,
      imapSecurity: 'SSL',
      smtpHost: 'smtp.example.com',
      smtpPort: 465,
      smtpSecurity: 'SSL',
      folders: [
        { remoteName: 'INBOX', localFolder: 'INBOX', messageCount: 2, unreadCount: 1 },
        { remoteName: 'Sent', localFolder: 'SENT', messageCount: 1, unreadCount: 0 }
      ]
    })
    vi.mocked(apiClient.connectMailAccount).mockResolvedValue({ id: 50 })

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
      provider: 'CUSTOM',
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
      provider: 'CUSTOM',
      preset: 'CUSTOM',
      email: 'agent@example.com',
      imapHost: 'imap.example.com',
      smtpHost: 'smtp.example.com'
    }))
  })

  it('keeps the QQ preset on the existing provider contract', async () => {
    vi.mocked(apiClient.connectMailAccount).mockResolvedValue({ id: 50 })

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

  it('keeps native mailbox rows read-only in the external account dialog', async () => {
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue([
      account({ id: 34, provider: 'NATIVE', email: 'review@smail.local' })
    ])

    const wrapper = mountDialog()
    await flushPromises()

    const row = wrapper.findAll('.account-row').find(item => item.text().includes('review@smail.local'))!
    expect(row.text()).toContain('请在「原生邮箱」中管理')
    expect(row.findAll('button')).toHaveLength(0)
  })

  it('treats isNative accounts as read-only even without the NATIVE provider value', async () => {
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue([
      account({ id: 35, provider: 'PROJECT', email: 'native@smail.local', isNative: true })
    ])

    const wrapper = mountDialog()
    await flushPromises()

    const row = wrapper.findAll('.account-row').find(item => item.text().includes('native@smail.local'))!
    expect(row.text()).toContain('请在「原生邮箱」中管理')
    expect(row.findAll('button')).toHaveLength(0)
  })

  it('restores the legacy PROJECT reconnect payload without sending IMAP fields', async () => {
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue([
      account({ id: 3, provider: 'PROJECT', email: 'project@smail.local' })
    ])
    vi.mocked(apiClient.connectMailAccount).mockResolvedValue({ id: 3 })

    const wrapper = mountDialog()
    await flushPromises()

    const row = wrapper.findAll('.account-row').find(item => item.text().includes('project@smail.local'))!
    await row.findAll('button').find(button => button.text().includes('重新连接'))!.trigger('click')
    await wrapper.find('input[type="password"]').setValue('project-secret')
    await buttonByText(wrapper, '连接邮箱').trigger('click')
    await flushPromises()

    expect(apiClient.connectMailAccount).toHaveBeenCalledWith({
      provider: 'PROJECT',
      email: 'project@smail.local',
      secret: 'project-secret',
      preset: 'PROJECT'
    })
  })

  it('clears the previous credential when reconnecting another mailbox', async () => {
    vi.mocked(apiClient.listMailAccounts).mockResolvedValue([
      account({ id: 1, provider: 'QQ', email: 'writer@qq.com' }),
      account({ id: 3, provider: 'PROJECT', email: 'project@smail.local' })
    ])

    const wrapper = mountDialog()
    await flushPromises()

    await wrapper.find('input[type="password"]').setValue('typed-for-writer')
    const projectRow = wrapper.findAll('.account-row').find(item => item.text().includes('project@smail.local'))!
    await projectRow.findAll('button').find(button => button.text().includes('重新连接'))!.trigger('click')

    const password = wrapper.find('input[type="password"]').element as HTMLInputElement
    expect(password.value).toBe('')
    expect(wrapper.find('input[type="email"]').element as HTMLInputElement).toHaveProperty('value', 'project@smail.local')
  })

  it('clears an old test result after the configuration changes', async () => {
    vi.mocked(apiClient.testImapSmtpConnection).mockResolvedValue({
      ok: true,
      imapOk: true,
      imapMessage: 'IMAP 登录成功',
      smtpOk: true,
      smtpMessage: 'SMTP 登录成功',
      preset: 'CUSTOM',
      imapHost: 'imap.example.com',
      imapPort: 993,
      imapSecurity: 'SSL',
      smtpHost: 'smtp.example.com',
      smtpPort: 465,
      smtpSecurity: 'SSL',
      folders: [{ remoteName: 'INBOX', localFolder: 'INBOX', messageCount: 1, unreadCount: 0 }]
    })

    const wrapper = mountDialog()
    await flushPromises()

    await buttonByText(wrapper, '自定义 IMAP / SMTP').trigger('click')
    await wrapper.find('input[type="email"]').setValue('agent@example.com')
    await wrapper.find('input[type="password"]').setValue('secret-code')
    await wrapper.find('input[placeholder="imap.example.com"]').setValue('imap.example.com')
    await wrapper.find('input[placeholder="smtp.example.com"]').setValue('smtp.example.com')
    await buttonByText(wrapper, '测试连接').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('IMAP 登录成功')

    await wrapper.find('input[placeholder="imap.example.com"]').setValue('imap.changed.example')
    await flushPromises()
    expect(wrapper.text()).not.toContain('IMAP 登录成功')
  })
})
