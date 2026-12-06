import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import EmptyReadingPane from '../components/EmptyReadingPane.vue'
import { initTheme, useTheme } from '../composables/useTheme'
import { useMailStore } from '../stores/mailStore'
import { formatRelativeTimeZh, senderAvatarStyle } from '../utils/formatTime'

describe('UI Redesign utilities & EmptyReadingPane', () => {
  beforeEach(() => {
    localStorage.clear()
    document.documentElement.removeAttribute('data-theme')
    setActivePinia(createPinia())
  })

  it('useTheme toggles light/dark and persists to localStorage and data-theme', () => {
    expect(initTheme()).toBe('light')
    expect(document.documentElement.getAttribute('data-theme')).toBe('light')

    const { theme, isDark, toggleTheme } = useTheme()
    expect(theme.value).toBe('light')
    expect(isDark.value).toBe(false)

    toggleTheme()
    expect(theme.value).toBe('dark')
    expect(isDark.value).toBe(true)
    expect(localStorage.getItem('smartmail_theme')).toBe('dark')
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark')
  })

  it('formatRelativeTimeZh formats Chinese relative dates and senderAvatarStyle is deterministic', () => {
    const now = new Date('2026-12-06T12:00:00Z').getTime()
    expect(formatRelativeTimeZh('2026-12-06T11:59:40Z', now)).toBe('刚刚')
    expect(formatRelativeTimeZh('2026-12-06T11:50:00Z', now)).toBe('10 分钟前')
    expect(formatRelativeTimeZh('2026-12-06T09:00:00Z', now)).toBe('3 小时前')
    expect(formatRelativeTimeZh('2026-12-05T10:00:00Z', now)).toBe('昨天')
    expect(formatRelativeTimeZh('2026-12-02T10:00:00Z', now)).toBe('4 天前')

    const a1 = senderAvatarStyle('teacher@smartmail.local')
    const a2 = senderAvatarStyle('teacher@smartmail.local')
    expect(a1.letter).toBe('T')
    expect(a1).toEqual(a2)
  })

  it('EmptyReadingPane displays unread stats and emits quick action events', async () => {
    const store = useMailStore()
    store.total = 12
    store.unreadCount = 3

    const wrapper = mount(EmptyReadingPane)
    expect(wrapper.text()).toContain('选择一封邮件开始阅读')
    expect(wrapper.text()).toContain('12')
    expect(wrapper.text()).toContain('3')

    const cards = wrapper.findAll('button.quick-card')
    expect(cards.length).toBe(3)
    await cards[0].trigger('click')
    await cards[1].trigger('click')
    await cards[2].trigger('click')

    expect(wrapper.emitted('composeClick')).toBeTruthy()
    expect(wrapper.emitted('globalAgentClick')).toBeTruthy()
    expect(wrapper.emitted('settingsClick')).toBeTruthy()
  })
})
