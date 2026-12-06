import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import ComposeDialog from '../components/ComposeDialog.vue'
import MailboxOnboarding from '../components/MailboxOnboarding.vue'
import SettingsDialog from '../components/SettingsDialog.vue'
import Sidebar from '../components/Sidebar.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, ProviderCapabilities } from '../types/mail'

const SMARTMAIL_CAPS: ProviderCapabilities = {
  available: true,
  phaseHint: 'Phase 1 (已启用)',
  displayName: 'SmartMail 自有邮箱',
  description: '自有域名邮箱',
  supportsOAuth: false,
  supportsImapSmtp: false,
  supportsSelfProvision: true,
  supportsIncrementalSync: false,
  supportsThreads: true,
  supportsLabels: false,
  supportsFolders: true,
  supportsSend: true
}

function makeAccount(id: number, emailAddress: string, displayName: string, isDefault = false): MailAccount {
  return {
    id,
    providerType: 'SMARTMAIL',
    providerAccountId: `sm_${id}`,
    emailAddress,
    displayName,
    status: 'ACTIVE',
    syncStatus: 'IDLE',
    isDefault,
    unreadCount: id === 1 ? 2 : 1,
    capabilities: SMARTMAIL_CAPS
  }
}

vi.mock('../api/client', () => ({
  getMailAccounts: vi.fn().mockResolvedValue([]),
  getProviderDescriptors: vi.fn().mockResolvedValue([
    { providerType: 'SMARTMAIL', domain: 'smartmail.local', capabilities: { available: true, phaseHint: 'Phase 1', displayName: 'SmartMail', description: 'Own', supportsOAuth: false, supportsImapSmtp: false, supportsSelfProvision: true, supportsIncrementalSync: false, supportsThreads: true, supportsLabels: false, supportsFolders: true, supportsSend: true } },
    { providerType: 'GMAIL', domain: null, capabilities: { available: false, phaseHint: 'Phase 2 接入中', displayName: 'Gmail', description: 'OAuth', supportsOAuth: true, supportsImapSmtp: false, supportsSelfProvision: false, supportsIncrementalSync: true, supportsThreads: true, supportsLabels: true, supportsFolders: false, supportsSend: true } },
    { providerType: 'IMAP_SMTP', domain: null, capabilities: { available: false, phaseHint: 'Phase 3 接入中', displayName: 'QQ 邮箱 / IMAP·SMTP', description: 'IMAP', supportsOAuth: false, supportsImapSmtp: true, supportsSelfProvision: false, supportsIncrementalSync: true, supportsThreads: false, supportsLabels: false, supportsFolders: true, supportsSend: true } }
  ]),
  provisionSmartMailAccount: vi.fn(),
  setDefaultMailAccount: vi.fn(),
  disconnectMailAccount: vi.fn(),
  syncMailAccount: vi.fn(),
  sendMail: vi.fn(),
  getAgentHealth: vi.fn().mockResolvedValue({
    globalEnabled: true, userAiEnabled: true, agentAutoWriteEnabled: false,
    reachable: true, status: 'UP', pluginVersion: '0.1.0', provider: 'RULES',
    model: 'deterministic-rules-v2', llmConfigured: false, capabilities: {}, llmUsage: {}
  }),
  listMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 3, newMailCount: 0, inboxCount: 3, junkCount: 0, unreadByLabel: {}, cursor: ''
  })
}))

describe('Phase 1 Multi-Account & MailProvider UI', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    setActivePinia(createPinia())
  })

  it('MailboxOnboarding renders 3 providers and provisions SmartMail account', async () => {
    const store = useMailStore()
    store.user = { id: '10', email: 'zero@gmail.com', name: 'ZeroUser' }
    store.mailDomain = 'smartmail.local'
    store.accountsLoaded = true
    store.providerDescriptors = [
      { providerType: 'GMAIL', domain: null, capabilities: { available: false, phaseHint: 'Phase 2 接入中', displayName: 'Gmail', description: 'OAuth', supportsOAuth: true, supportsImapSmtp: false, supportsSelfProvision: false, supportsIncrementalSync: true, supportsThreads: true, supportsLabels: true, supportsFolders: false, supportsSend: true } },
      { providerType: 'IMAP_SMTP', domain: null, capabilities: { available: false, phaseHint: 'Phase 3 接入中', displayName: 'QQ 邮箱 / IMAP·SMTP', description: 'IMAP', supportsOAuth: false, supportsImapSmtp: true, supportsSelfProvision: false, supportsIncrementalSync: true, supportsThreads: false, supportsLabels: false, supportsFolders: true, supportsSend: true } }
    ]

    const created = makeAccount(1, 'zero@smartmail.local', 'ZeroUser', true)
    vi.mocked(apiClient.provisionSmartMailAccount).mockResolvedValue(created)
    vi.mocked(apiClient.getMailAccounts).mockResolvedValue([created])

    const wrapper = mount(MailboxOnboarding)
    expect(wrapper.text()).toContain('连接你的第一个邮箱账户')
    expect(wrapper.text()).toContain('Phase 2 接入中')
    expect(wrapper.text()).toContain('Phase 3 接入中')

    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('zero')
    await wrapper.find('form').trigger('submit.prevent')
    await flushPromises()

    expect(apiClient.provisionSmartMailAccount).toHaveBeenCalledWith({
      prefix: 'zero',
      displayName: 'ZeroUser',
      inviteCode: undefined
    })
    expect(store.accounts).toHaveLength(1)
  })

  it('Sidebar filters mails by selected account and ComposeDialog sends with chosen accountId', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: '李明轩' }
    store.accountsLoaded = true
    const primary = makeAccount(1, 'demo@smartmail.local', '个人主邮箱', true)
    const work = makeAccount(2, 'demo-work@smartmail.local', '课程项目邮箱', false)
    store.accounts = [primary, work]
    vi.mocked(apiClient.getMailAccounts).mockResolvedValue([primary, work])

    const sidebar = mount(Sidebar, {
      global: { stubs: { 'el-dialog': true } }
    })
    const accountButtons = sidebar.findAll('button.account-switch-btn')
    expect(accountButtons).toHaveLength(3)

    await accountButtons[2].trigger('click')
    await flushPromises()
    expect(store.activeAccountId).toBe(2)
    expect(apiClient.listWorkspaceMailItems).toHaveBeenCalledWith('inbox', undefined, undefined, 1, 20, 2)

    // ComposeDialog allows picking sender accountId
    store.userSettings.preSendCheckEnabled = false
    vi.mocked(apiClient.sendMail).mockResolvedValue({
      mailId: 50,
      messageNo: 'SM-50',
      delivery: { delivered: ['alice@smartmail.local'], failed: [] }
    })
    const compose = mount(ComposeDialog, {
      props: { modelValue: true },
      global: { stubs: { PreSendCheckModal: true } }
    })
    const select = compose.find('select.from-select')
    await select.setValue('2')
    const fields = compose.findAll('input.field')
    await fields[0].setValue('alice@smartmail.local')
    await fields[3].setValue('Multi-account compose test')
    await compose.find('textarea.content').setValue('Sending from demo-work account')
    await compose.find('button.send-btn').trigger('click')
    await flushPromises()

    expect(apiClient.sendMail).toHaveBeenCalledWith(
      expect.objectContaining({
        accountId: 2,
        to: ['alice@smartmail.local'],
        subject: 'Multi-account compose test'
      })
    )
  })

  it('SettingsDialog supports two-stage disconnect with optional Zero-style purgeData=true', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: '李明轩' }
    const primary = makeAccount(1, 'demo@smartmail.local', '个人主邮箱', true)
    store.accounts = [primary]
    store.accountsLoaded = true
    vi.mocked(apiClient.getMailAccounts).mockResolvedValue([primary])
    vi.mocked(apiClient.disconnectMailAccount).mockResolvedValue({
      accountId: 1,
      status: 'PURGED',
      purgedData: true,
      purgedItemsCount: 4,
      newDefaultAccountId: null
    })

    const wrapper = mount(SettingsDialog, {
      props: {
        modelValue: true,
        pollInterval: 30,
        lastSyncedAt: null,
        syncing: false
      },
      global: {
        stubs: {
          'el-dialog': {
            template: '<div class="el-dialog-stub"><slot /><slot name="footer" /></div>',
            props: ['modelValue', 'title', 'width']
          }
        }
      }
    })
    await flushPromises()

    const mailboxTab = wrapper.findAll('.tabs button').find(btn => btn.text() === '邮箱账户')
    expect(mailboxTab).toBeDefined()
    await mailboxTab!.trigger('click')

    expect(wrapper.text()).toContain('demo@smartmail.local')
    const disconnectBtn = wrapper.findAll('.mailbox-actions button').find(btn => btn.text() === '解绑')
    await disconnectBtn!.trigger('click')

    expect(wrapper.text()).toContain('确认解绑 demo@smartmail.local')
    const purgeCheckbox = wrapper.find('.purge-checkbox input[type="checkbox"]')
    await purgeCheckbox.setValue(true)

    const confirmBtn = wrapper.findAll('.disconnect-confirm-card button').find(btn => btn.text() === '确认解绑')
    await confirmBtn!.trigger('click')
    await flushPromises()

    expect(apiClient.disconnectMailAccount).toHaveBeenCalledWith(1, true)
  })
})
