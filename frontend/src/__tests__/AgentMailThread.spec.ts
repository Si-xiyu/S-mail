import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { MailKeyAttributionEntry } from '../types/mail'
import AgentMailThread from '../views/agent-mail/AgentMailThread.vue'

const mocks = vi.hoisted(() => ({
  getMailItemKeyAttribution: vi.fn()
}))

vi.mock('../api/client', () => ({
  getMailItemKeyAttribution: mocks.getMailItemKeyAttribution
}))

const entry = (overrides: Partial<MailKeyAttributionEntry> = {}): MailKeyAttributionEntry => ({
  operation: 'READ_DETAIL',
  maskedKey: 'smk_abcd1...',
  occurredAt: '2026-12-09T10:00:00',
  bot: null,
  ...overrides
})

const mountThread = (itemId: number | null = 7) =>
  mount(AgentMailThread, {
    props: {
      itemId,
      accountId: 10,
      accountEmail: 'agent-a@smail.example'
    },
    global: {
      stubs: {
        MailDetailDrawer: true
      }
    }
  })

describe('AgentMailThread Key attribution', () => {
  beforeEach(() => {
    mocks.getMailItemKeyAttribution.mockReset()
  })

  it('shows the masked external Key and the real read operation', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({
      itemId: 7,
      accountId: 10,
      entries: [entry()]
    })

    const wrapper = mountThread()
    await flushPromises()

    expect(mocks.getMailItemKeyAttribution).toHaveBeenCalledWith(7)
    const usage = wrapper.find('.thread-key-usage')
    expect(usage.text()).toContain('外部 Key')
    expect(usage.text()).toContain('smk_abcd1...')
    expect(usage.text()).toContain('读取邮件详情')
    expect(usage.text()).not.toContain('无归因记录')
    expect(wrapper.find('.key-usage-chip').attributes('title')).toContain('读取邮件详情')
    // 头部只显示真实事件，不出现 Bot 推断。
    expect(usage.text()).not.toContain('Bot')
  })

  it('shows the send operation when a submitted send matches the item', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({
      itemId: 7,
      accountId: 10,
      entries: [entry({ operation: 'SEND' })]
    })

    const wrapper = mountThread()
    await flushPromises()

    expect(wrapper.find('.thread-key-usage').text()).toContain('发送邮件')
  })

  it('labels a declared Bot as an external Key binding instead of a runtime identity', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({
      itemId: 7,
      accountId: 10,
      entries: [
        entry({ bot: { botId: 'builtin-assistant', name: 'SMail 助手' } }),
        entry({ maskedKey: 'smk_efgh2...' })
      ]
    })

    const wrapper = mountThread()
    await flushPromises()

    const usage = wrapper.find('.thread-key-usage')
    expect(usage.text()).toContain('外部 Key · 绑定 SMail 助手')
    expect(usage.text()).toContain('外部 Key')
    expect(usage.text()).toContain('读取邮件详情')
    expect(usage.find('svg.lucide-bot').exists()).toBe(false)

    // Edge 复验依赖这个稳定类识别带声明绑定的行。
    const chips = wrapper.findAll('.key-usage-chip')
    expect(chips).toHaveLength(2)
    expect(chips[0].classes()).toContain('is-bot')
    expect(chips[1].classes()).not.toContain('is-bot')
  })

  it('shows no-attribution state when there are no events', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({ itemId: 7, accountId: 10, entries: [] })

    const wrapper = mountThread()
    await flushPromises()

    expect(wrapper.find('.thread-key-usage').text()).toContain('无归因记录')
    expect(wrapper.find('.key-usage-chip').exists()).toBe(false)
  })

  it('caps the visible chips and reports how many more events exist', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({
      itemId: 7,
      accountId: 10,
      entries: [entry(), entry({ occurredAt: '2026-12-09T11:00:00' }), entry()]
    })

    const wrapper = mountThread()
    await flushPromises()

    expect(wrapper.findAll('.key-usage-chip')).toHaveLength(2)
    expect(wrapper.find('.thread-key-usage').text()).toContain('+1')
  })

  it('shows a read error without inventing attribution', async () => {
    mocks.getMailItemKeyAttribution.mockRejectedValue(new Error('boom'))

    const wrapper = mountThread()
    await flushPromises()

    expect(wrapper.find('.thread-key-usage').text()).toContain('无法读取 Key 归因')
    expect(wrapper.find('.key-usage-chip').exists()).toBe(false)
  })

  it('does not call the endpoint without a selected item', async () => {
    const wrapper = mountThread(null)
    await flushPromises()

    expect(mocks.getMailItemKeyAttribution).not.toHaveBeenCalled()
    expect(wrapper.find('.thread-key-usage').exists()).toBe(false)
  })
})
