import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as apiClient from '../api/client'
import BotsPage from '../pages/BotsPage.vue'
import type { BotSessionDetail, BotSessionSummary, BotSummary } from '../types/mail'

vi.mock('../api/client', () => ({
  listBots: vi.fn(),
  listBotSessions: vi.fn(),
  createBotSession: vi.fn(),
  getBotSession: vi.fn(),
  chatWithAgent: vi.fn()
}))

const bot: BotSummary = {
  id: 'builtin-assistant',
  name: 'SMail 助手',
  description: '内置邮件助手'
}

let sessions: BotSessionSummary[] = []
let detail: BotSessionDetail | null = null
let nextSessionId = 11

const summaryOf = (source: BotSessionDetail): BotSessionSummary => ({
  id: source.id,
  botId: source.botId,
  title: source.title,
  kind: 'chat',
  preview: source.messages[source.messages.length - 1]?.content ?? null,
  lastMessageRole: source.messages[source.messages.length - 1]?.role ?? null,
  lastMessageAt: source.lastMessageAt,
  createdAt: source.createdAt,
  updatedAt: source.updatedAt
})

const seedChatDetail = (title = '项目进度怎么安排'): BotSessionDetail => ({
  id: 11,
  botId: 'builtin-assistant',
  title,
  kind: 'chat',
  createdAt: '2026-12-09T19:20:00',
  updatedAt: '2026-12-09T19:30:00',
  lastMessageAt: '2026-12-09T19:30:00',
  messages: [
    { id: 1, role: 'user', content: '项目进度怎么安排', createdAt: '2026-12-09T19:20:00' },
    {
      id: 2,
      role: 'assistant',
      content: '目前进展顺利，下周进入联调。',
      toolCalls: [{ tool: 'rag_tool', source: 'BACKEND' }],
      createdAt: '2026-12-09T19:30:00'
    }
  ]
})

const mountPage = async () => {
  const wrapper = mount(BotsPage)
  await flushPromises()
  return wrapper
}

describe('BotsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    sessions = []
    detail = null
    nextSessionId = 11

    vi.mocked(apiClient.listBots).mockResolvedValue([bot])
    vi.mocked(apiClient.listBotSessions).mockImplementation(async (_botId, kind = 'all') => {
      if (kind === 'run') return []
      return sessions
    })
    vi.mocked(apiClient.createBotSession).mockImplementation(async () => {
      const created: BotSessionDetail = {
        id: nextSessionId++,
        botId: bot.id,
        title: '新对话',
        kind: 'chat',
        createdAt: '2026-12-09T19:35:00',
        updatedAt: '2026-12-09T19:35:00',
        lastMessageAt: '2026-12-09T19:35:00',
        messages: []
      }
      detail = created
      sessions = [summaryOf(created)]
      return created
    })
    vi.mocked(apiClient.getBotSession).mockImplementation(async sessionId => {
      if (!detail || detail.id !== sessionId) throw new Error('会话不存在')
      return detail
    })
    vi.mocked(apiClient.chatWithAgent).mockImplementation(async payload => {
      if (!detail) throw new Error('会话不存在')
      const now = new Date().toISOString()
      const title = payload.message.slice(0, 40)
      detail = {
        ...detail,
        title,
        updatedAt: now,
        lastMessageAt: now,
        messages: [
          ...detail.messages,
          { id: 101, role: 'user', content: payload.message, createdAt: now },
          {
            id: 102,
            role: 'assistant',
            content: '项目进展顺利，下周进入联调。',
            toolCalls: [],
            createdAt: now
          }
        ]
      }
      sessions = [summaryOf(detail)]
      return {
        sessionId: payload.sessionId ?? 'as_test',
        status: 'SUCCEEDED',
        answer: '项目进展顺利，下周进入联调。',
        mode: 'llm',
        provider: 'QWEN',
        model: 'qwen-plus',
        fallbackReason: null,
        toolCalls: [],
        pendingActions: [],
        botSessionId: detail.id,
        retryable: false
      }
    })
  })

  it('creates a session, sends the first message and refreshes the middle list title', async () => {
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('SMail 助手')
    expect(wrapper.text()).toContain('还没有会话')

    await wrapper.find('.empty-action').trigger('click')
    await flushPromises()

    expect(apiClient.createBotSession).toHaveBeenCalledWith('builtin-assistant', { kind: 'chat' })
    expect(wrapper.find('.composer textarea').exists()).toBe(true)

    await wrapper.find('.composer textarea').setValue('项目进度如何？')
    await wrapper.find('.send-button').trigger('click')
    await flushPromises()
    await flushPromises()

    const chatPayload = vi.mocked(apiClient.chatWithAgent).mock.calls[0][0]
    expect(chatPayload).toMatchObject({
      scope: 'GLOBAL',
      message: '项目进度如何？',
      botSessionId: 11
    })
    expect(chatPayload.sessionId).toMatch(/^bot_/)
    expect(chatPayload.sessionId).not.toBe('11')
    expect(apiClient.getBotSession).toHaveBeenCalledWith(11)
    expect(wrapper.text()).toContain('项目进展顺利，下周进入联调。')
    expect(wrapper.find('.session-title').text()).toContain('项目进度如何？')
    expect((wrapper.find('.composer textarea').element as HTMLTextAreaElement).value).toBe('')
  })

  it('keeps the draft on failure and retries against the same bot session', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.empty-action').trigger('click')
    await flushPromises()

    vi.mocked(apiClient.chatWithAgent).mockRejectedValueOnce(new Error('网络断开'))
    await wrapper.find('.composer textarea').setValue('邮件怎么整理？')
    await wrapper.find('.send-button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.inline-banner.error').text()).toContain('网络断开')
    expect(wrapper.find('.inline-banner.error').text()).toContain('输入内容已保留')
    expect((wrapper.find('.composer textarea').element as HTMLTextAreaElement).value).toBe('邮件怎么整理？')

    await wrapper.find('.inline-banner.error .text-button').trigger('click')
    await flushPromises()
    await flushPromises()

    expect(apiClient.chatWithAgent).toHaveBeenCalledTimes(2)
    expect(vi.mocked(apiClient.chatWithAgent).mock.calls[1][0].botSessionId).toBe(11)
    expect(wrapper.text()).toContain('项目进展顺利，下周进入联调。')
    expect((wrapper.find('.composer textarea').element as HTMLTextAreaElement).value).toBe('')
  })

  it('switches to the automatic-run filter and shows an empty read-only placeholder', async () => {
    detail = seedChatDetail()
    sessions = [summaryOf(detail)]
    const wrapper = await mountPage()

    expect(wrapper.find('.session-title').text()).toBe('项目进度怎么安排')
    expect(wrapper.get('.conversation-panel .message-row.assistant').text()).toContain('目前进展顺利，下周进入联调。')

    const runTab = wrapper.findAll('.filter-tab').find(tab => tab.text() === '自动运行')!
    await runTab.trigger('click')
    await flushPromises()

    expect(apiClient.listBotSessions).toHaveBeenLastCalledWith('builtin-assistant', 'run')
    expect(runTab.attributes('aria-selected')).toBe('true')
    expect(wrapper.get('.session-panel .empty-state').text()).toContain('自动运行记录即将支持')
    expect(wrapper.get('.conversation-panel .panel-state.empty').text()).toContain('自动运行记录即将支持')
    expect(wrapper.find('.session-row').exists()).toBe(false)
    expect(wrapper.find('.new-button').exists()).toBe(false)
    expect(wrapper.find('.empty-action').exists()).toBe(false)
    expect(wrapper.find('.primary-button').exists()).toBe(false)
    expect(wrapper.find('.composer textarea').exists()).toBe(false)
  })
})
