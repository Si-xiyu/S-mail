import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import BotSessionList from '../views/bots/BotSessionList.vue'
import type { BotSessionSummary } from '../types/mail'

const chatSession: BotSessionSummary = {
  id: 11,
  botId: 'builtin-assistant',
  title: '项目进度怎么安排',
  kind: 'chat',
  preview: '项目进展顺利，下周进入联调。',
  lastMessageRole: 'assistant',
  lastMessageAt: '2026-12-09T19:30:00',
  createdAt: '2026-12-09T19:20:00',
  updatedAt: '2026-12-09T19:30:00'
}

const runSession: BotSessionSummary = {
  id: 12,
  botId: 'builtin-assistant',
  title: '收到新邮件触发 · 已回复',
  kind: 'run',
  preview: '已回复客户邮件。',
  lastMessageRole: 'assistant',
  lastMessageAt: '2026-12-09T19:31:00',
  createdAt: '2026-12-09T19:31:00',
  updatedAt: '2026-12-09T19:31:00'
}

describe('BotSessionList', () => {
  it('renders summaries and emits the selected filter and session', async () => {
    const wrapper = mount(BotSessionList, {
      props: { sessions: [chatSession], selectedSessionId: 11 }
    })

    expect(wrapper.text()).toContain('项目进度怎么安排')
    expect(wrapper.text()).toContain('项目进展顺利，下周进入联调。')
    expect(wrapper.find('.session-row.active').exists()).toBe(true)
    expect(wrapper.find('.filter-tab.active').text()).toBe('全部')

    await wrapper.findAll('.filter-tab')[1].trigger('click')
    expect(wrapper.emitted('update:filter')).toEqual([['chat']])

    await wrapper.find('.session-row').trigger('click')
    expect(wrapper.emitted('selectSession')).toEqual([[11]])
  })

  it('shows the automatic-run placeholder without a create entry', () => {
    const wrapper = mount(BotSessionList, {
      props: { sessions: [], filter: 'run' }
    })

    expect(wrapper.text()).toContain('自动运行记录即将支持')
    expect(wrapper.find('.new-button').exists()).toBe(false)
    expect(wrapper.find('.empty-action').exists()).toBe(false)
  })

  it('marks run records as read-only and keeps the create entry for chat', () => {
    const wrapper = mount(BotSessionList, {
      props: { sessions: [runSession], filter: 'all' }
    })

    expect(wrapper.text()).toContain('自动运行 · 即将支持')
    expect(wrapper.find('.new-button').exists()).toBe(true)
  })

  it('offers a new conversation from the empty chat state', async () => {
    const wrapper = mount(BotSessionList, {
      props: { sessions: [], filter: 'all' }
    })

    const action = wrapper.find('.empty-action')
    expect(action.text()).toContain('开始新对话')
    await action.trigger('click')
    expect(wrapper.emitted('createSession')).toEqual([[]])
  })
})
