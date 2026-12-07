import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import GlobalAgentDrawer from '../components/GlobalAgentDrawer.vue'
import { useMailStore } from '../stores/mailStore'
import type { MailAccount, ProviderCapabilities } from '../types/mail'

const CAPS: ProviderCapabilities = {
  available: true,
  phaseHint: 'Phase 3',
  displayName: 'QQ',
  description: 'QQ',
  supportsOAuth: false,
  supportsImapSmtp: true,
  supportsSelfProvision: false,
  supportsIncrementalSync: true,
  supportsThreads: false,
  supportsLabels: false,
  supportsFolders: true,
  supportsSend: true
}

function makeAccount(id: number, emailAddress: string, displayName: string): MailAccount {
  return {
    id,
    providerType: 'IMAP_SMTP',
    providerAccountId: `imap_${id}`,
    emailAddress,
    displayName,
    status: 'ACTIVE',
    syncStatus: 'IDLE',
    isDefault: id === 1,
    unreadCount: 0,
    capabilities: CAPS
  }
}

vi.mock('../api/client', () => ({
  getAgentHealth: vi.fn().mockResolvedValue({
    globalEnabled: true,
    userAiEnabled: true,
    agentAutoWriteEnabled: false,
    reachable: true,
    status: 'UP',
    pluginVersion: '0.1.0',
    provider: 'RULES',
    model: 'hybrid-rrf-v1',
    llmConfigured: false,
    capabilities: { ragTool: 'HYBRID_RRF_BACKEND' },
    llmUsage: {}
  }),
  chatWithAgent: vi.fn()
}))

describe('Phase 7 GlobalAgentDrawer Hybrid RAG UX', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('defaults scope to activeAccountId, passes context.accountId, and renders rich account citations', async () => {
    const store = useMailStore()
    store.accounts = [
      makeAccount(1, 'demo@smartmail.local', '自有邮箱'),
      makeAccount(5, 'tester@qq.com', 'QQ工作邮箱')
    ]
    store.activeAccountId = 5

    vi.mocked(apiClient.chatWithAgent).mockResolvedValue({
      sessionId: 's1',
      status: 'SUCCEEDED',
      answer: '在 QQ 邮箱中找到 [#1] 课程答辩邮件。',
      mode: 'rules-fallback',
      provider: 'RULES',
      model: 'hybrid-rrf-v1',
      toolCalls: [
        {
          tool: 'rag_tool',
          status: 'SUCCESS',
          source: 'BACKEND',
          output: {
            retrievalMode: 'HYBRID_RRF_LOCAL',
            records: [
              {
                mailItemId: 88,
                subject: '课程答辩通知',
                senderEmail: 'teacher@qq.com',
                accountEmail: 'tester@qq.com',
                folder: 'INBOX',
                score: 0.94,
                snippet: '请周五参加课程答辩。'
              }
            ]
          }
        }
      ],
      pendingActions: []
    })

    const wrapper = mount(GlobalAgentDrawer, {
      props: { modelValue: false }
    })
    await wrapper.setProps({ modelValue: true })
    await flushPromises()

    const select = wrapper.find('select.scope-select')
    expect(select.exists()).toBe(true)
    expect((select.element as HTMLSelectElement).value).toBe('5')

    await wrapper.find('.footer input').setValue('课程答辩通知')
    await wrapper.find('.footer button').trigger('click')
    await flushPromises()

    expect(apiClient.chatWithAgent).toHaveBeenCalledWith(expect.objectContaining({
      scope: 'GLOBAL',
      message: '课程答辩通知',
      context: { accountId: 5 }
    }))
    expect(wrapper.text()).toContain('HYBRID_RRF_LOCAL')
    expect(wrapper.text()).toContain('[#1] 课程答辩通知')
    expect(wrapper.text()).toContain('[tester@qq.com]')
    expect(wrapper.text()).toContain('相关度 0.94')

    await wrapper.find('button.citation-card').trigger('click')
    expect(wrapper.emitted('openItem')).toEqual([[88]])
  })
})
