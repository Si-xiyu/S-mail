import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import SettingsDialog from '../components/SettingsDialog.vue'
import { useMailStore } from '../stores/mailStore'

vi.mock('../api/client', () => ({
  getAgentHealth: vi.fn().mockResolvedValue({
    globalEnabled: true,
    userAiEnabled: true,
    agentAutoWriteEnabled: false,
    reachable: true,
    status: 'UP',
    pluginVersion: '0.1.0',
    provider: 'RULES',
    model: 'deterministic-rules-v2',
    llmConfigured: false,
    capabilities: {},
    llmUsage: {}
  }),
  updateUserSettings: vi.fn().mockResolvedValue({
    aiEnabled: true,
    agentAutoWriteEnabled: false,
    llmProvider: 'QWEN',
    llmBaseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    llmModel: 'qwen-plus',
    hasApiKey: true,
    apiKeyMasked: 'sk-q****7890'
  }),
  testLlmSettings: vi.fn().mockResolvedValue({
    ok: true,
    provider: 'QWEN',
    model: 'qwen-plus',
    latencyMs: 180,
    message: '连接成功（耗时 180 ms）'
  }),
  reanalyzeRecentMails: vi.fn().mockResolvedValue({
    queuedCount: 5,
    checkedCount: 5,
    status: 'QUEUED'
  }),
  listMailbox: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  listWorkspaceMailItems: vi.fn().mockResolvedValue({ records: [], total: 0, page: 1, pageSize: 20 }),
  getWorkspaceViews: vi.fn().mockResolvedValue({ views: [], folders: [], categories: [] }),
  pollNotifications: vi.fn().mockResolvedValue({
    unreadCount: 0, newMailCount: 0, inboxCount: 0, junkCount: 0, unreadByLabel: {}, cursor: ''
  })
}))

const mountDialog = () =>
  mount(SettingsDialog, {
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

describe('SettingsDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('renders AI plugin toggles and dispatches settings update', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: '李明轩' }

    const wrapper = mountDialog()

    expect(wrapper.text()).toContain('启用 AI Plugin 工作台')
    expect(wrapper.text()).toContain('Agent 自动执行写操作')
    expect(wrapper.text()).toContain('发送前 AI 智能检查')
    expect(wrapper.text()).toContain('自定义大模型 API')

    const checkboxes = wrapper.findAll('input[type="checkbox"]')
    expect(checkboxes.length).toBe(3)
    await checkboxes[2].setValue(false)
    await flushPromises()
    expect(apiClient.updateUserSettings).toHaveBeenCalledWith({ preSendCheckEnabled: false })
    await checkboxes[0].setValue(false)
    await flushPromises()
    expect(apiClient.updateUserSettings).toHaveBeenCalledWith({ aiEnabled: false })
  })

  it('allows applying preset, testing connection, and saving custom API key', async () => {
    const store = useMailStore()
    store.user = { id: '1', email: 'demo@smartmail.local', name: '李明轩' }

    const wrapper = mountDialog()

    const qwenBtn = wrapper.findAll('button.preset-chip').find(btn => btn.text() === '通义千问')
    expect(qwenBtn).toBeDefined()
    await qwenBtn!.trigger('click')

    const inputs = wrapper.findAll('.llm-form input')
    expect((inputs[0].element as HTMLInputElement).value).toBe('https://dashscope.aliyuncs.com/compatible-mode/v1')
    expect((inputs[1].element as HTMLInputElement).value).toBe('qwen-plus')

    await inputs[2].setValue('sk-qwen-1234567890')

    const testBtn = wrapper.findAll('button').find(btn => btn.text().includes('测试连接'))
    await testBtn!.trigger('click')
    expect(apiClient.testLlmSettings).toHaveBeenCalledWith({
      llmProvider: 'QWEN',
      llmBaseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      llmModel: 'qwen-plus',
      llmApiKey: 'sk-qwen-1234567890'
    })

    const saveBtn = wrapper.findAll('button').find(btn => btn.text().includes('保存模型配置'))
    await saveBtn!.trigger('click')
    expect(apiClient.updateUserSettings).toHaveBeenCalledWith({
      llmProvider: 'QWEN',
      llmBaseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      llmModel: 'qwen-plus',
      llmApiKey: 'sk-qwen-1234567890'
    })
  })
})
