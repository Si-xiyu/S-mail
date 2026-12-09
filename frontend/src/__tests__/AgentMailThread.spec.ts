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
  decision: 'ALLOW',
  maskedKey: 'smk_abcd1...',
  keyName: 'reader',
  reason: null,
  occurredAt: '2026-12-09T10:00:00',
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
    expect(wrapper.find('.key-usage-chip').attributes('title')).toContain('reader')
    // 头部只显示真实事件，不出现 Bot 推断。
    expect(usage.text()).not.toContain('Bot')
  })

  it('shows the send operation when a submitted send matches the item', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({
      itemId: 7,
      accountId: 10,
      entries: [entry({ operation: 'SEND', keyName: 'sender' })]
    })

    const wrapper = mountThread()
    await flushPromises()

    expect(wrapper.find('.thread-key-usage').text()).toContain('发送邮件')
    expect(wrapper.find('.key-usage-chip').attributes('title')).toContain('sender')
  })

  it('marks a denied read attempt instead of presenting it as a completed read', async () => {
    mocks.getMailItemKeyAttribution.mockResolvedValue({
      itemId: 7,
      accountId: 10,
      entries: [entry({ decision: 'DENY', reason: 'READ_FORBIDDEN' })]
    })

    const wrapper = mountThread()
    await flushPromises()

    const chip = wrapper.find('.key-usage-chip')
    expect(chip.text()).toContain('读取邮件详情')
    expect(chip.text()).toContain('（已拒绝）')
    expect(chip.classes()).toContain('is-denied')
    expect(chip.attributes('title')).toContain('READ_FORBIDDEN')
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
