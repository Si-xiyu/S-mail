import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import ImapConnectForm from '../components/ImapConnectForm.vue'
import MailboxOnboarding from '../components/MailboxOnboarding.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, ProviderCapabilities } from '../types/mail'

const IMAP_CAPS: ProviderCapabilities = {
  available: true,
  phaseHint: 'Phase 3 (已启用)',
  displayName: 'QQ 邮箱 / IMAP·SMTP',
  description: 'IMAP/SMTP',
  supportsOAuth: false,
  supportsImapSmtp: true,
  supportsSelfProvision: false,
  supportsIncrementalSync: true,
  supportsThreads: false,
  supportsLabels: false,
  supportsFolders: true,
  supportsSend: true
}

const qqAccount: MailAccount = {
  id: 8,
  providerType: 'IMAP_SMTP',
  providerAccountId: 'imap_8',
  emailAddress: 'tester@qq.com',
  displayName: '我的 QQ 邮箱',
  status: 'ACTIVE',
  syncStatus: 'SYNCED',
  isDefault: true,
  unreadCount: 3,
  capabilities: IMAP_CAPS
}

vi.mock('../api/client', () => ({
  getMailAccounts: vi.fn().mockResolvedValue([]),
  getProviderDescriptors: vi.fn().mockResolvedValue([]),
  testImapSmtpConnection: vi.fn().mockResolvedValue({
    ok: true,
    imapOk: true,
    imapMessage: 'IMAP 连接成功',
    smtpOk: true,
    smtpMessage: 'SMTP 连接成功',
    resolvedPreset: 'QQ',
    imapHost: 'imap.qq.com',
    imapPort: 993,
    smtpHost: 'smtp.qq.com',
    smtpPort: 465,
    discoveredFolders: ['INBOX (INBOX)', 'Sent Messages (SENT)']
  }),
  connectImapSmtpAccount: vi.fn(),
  provisionSmartMailAccount: vi.fn(),
  listMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 3, newMailCount: 0, inboxCount: 3, junkCount: 0, unreadByLabel: {}, cursor: ''
  })
}))

describe('Phase 3 QQ / IMAP·SMTP connection UI', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('ImapConnectForm tests connection and connects QQ mailbox via store', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: 'Tester' }
    vi.mocked(apiClient.connectImapSmtpAccount).mockResolvedValue(qqAccount)
    vi.mocked(apiClient.getMailAccounts).mockResolvedValue([qqAccount])

    const wrapper = mount(ImapConnectForm)
    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('tester@qq.com')
    await inputs[1].setValue('dummy-auth-code-16')
    await inputs[2].setValue('我的 QQ 邮箱')

    await wrapper.find('button.test-btn').trigger('click')
    await flushPromises()
    expect(apiClient.testImapSmtpConnection).toHaveBeenCalledWith(
      expect.objectContaining({
        emailAddress: 'tester@qq.com',
        authCode: 'dummy-auth-code-16',
        preset: 'QQ',
        imapHost: 'imap.qq.com',
        imapPort: 993,
        smtpHost: 'smtp.qq.com',
        smtpPort: 465
      })
    )
    expect(wrapper.text()).toContain('IMAP 连接成功')

    await wrapper.find('button.connect-btn').trigger('click')
    await flushPromises()
    expect(apiClient.connectImapSmtpAccount).toHaveBeenCalledTimes(1)
    expect(store.accounts).toHaveLength(1)
    expect(wrapper.emitted('connected')).toBeTruthy()
  })

  it('MailboxOnboarding displays active IMAP/SMTP form alongside SmartMail', () => {
    const store = useMailStore()
    store.user = { id: '10', email: 'new@example.com', name: 'NewUser' }
    store.accountsLoaded = true
    store.providerDescriptors = [
      { providerType: 'IMAP_SMTP', domain: null, capabilities: IMAP_CAPS }
    ]

    const wrapper = mount(MailboxOnboarding)
    expect(wrapper.text()).toContain('Phase 3 (已启用)')
    expect(wrapper.find('button.connect-btn').exists()).toBe(true)
  })
})
